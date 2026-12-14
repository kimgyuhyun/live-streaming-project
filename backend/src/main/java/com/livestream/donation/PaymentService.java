package com.livestream.donation;

import com.livestream.common.error.BusinessException;
import com.livestream.common.error.ErrorCode;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.UUID;
import java.util.function.BooleanSupplier;
import java.util.regex.Pattern;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

@Service
class PaymentService {

    private static final Logger log = LoggerFactory.getLogger(PaymentService.class);
    private static final Pattern PAYMENT_ID = Pattern.compile("[a-f0-9]{32}");
    private static final int CANCELLATION_ALERT_ATTEMPTS = 5;

    private final String storeId;
    private final String kakaoChannelKey;
    private final boolean kakaoAvailable;
    private final ChargePaymentMapper payments;
    private final PointService points;
    private final PaymentGateway gateway;
    private final PaymentSettlement settlement;

    PaymentService(ChargePaymentMapper payments, PointService points, PaymentGateway gateway,
                   PaymentSettlement settlement, @Value("${app.portone.api-secret}") String apiSecret,
                   @Value("${app.portone.store-id}") String storeId,
                   @Value("${app.portone.kakaopay-channel-key}") String kakaoChannelKey) {
        this.payments = payments;
        this.points = points;
        this.gateway = gateway;
        this.settlement = settlement;
        this.storeId = storeId;
        this.kakaoChannelKey = kakaoChannelKey;
        this.kakaoAvailable = !PaymentMethod.available(apiSecret, kakaoChannelKey).isEmpty();
    }

    StartPaymentResponse start(long memberId, StartPaymentRequest request) {
        long amount = request.amount();
        if (amount < PointService.CHARGE_MIN || amount > PointService.CHARGE_MAX || amount % PointService.CHARGE_UNIT != 0) {
            throw new BusinessException(ErrorCode.INVALID_INPUT);
        }
        if (request.method() != PaymentMethod.KAKAOPAY || !kakaoAvailable || storeId.isBlank()) {
            throw new BusinessException(ErrorCode.PAYMENT_METHOD_UNAVAILABLE);
        }
        if (points.balance(memberId) + amount > PointService.HOLD_MAX) {
            throw new BusinessException(ErrorCode.POINT_BALANCE_LIMIT);
        }
        String paymentId = UUID.randomUUID().toString().replace("-", "");
        payments.insert(memberId, paymentId, request);
        return new StartPaymentResponse(paymentId, amount, "포인트 충전", storeId, kakaoChannelKey);
    }

    void ensureRegistered(String paymentId) {
        ChargePayment payment = requirePayment(paymentId);
        if (payment.status() == PaymentStatus.READY && payment.registeredAt() == null) {
            try {
                gateway.preRegister(payment.paymentId(), payment.amount());
            } catch (PaymentGatewayException unavailable) {
                throw new BusinessException(ErrorCode.PAYMENT_GATEWAY_UNAVAILABLE);
            }
            payments.markRegistered(payment.id());
        }
    }

    PaymentCompletionResponse complete(long memberId, String paymentId) {
        ChargePayment payment = requirePayment(paymentId);
        if (payment.memberId() != memberId) {
            throw new BusinessException(ErrorCode.PAYMENT_NOT_FOUND);
        }
        try {
            confirm(payment);
        } catch (PaymentGatewayException unavailable) {
            // 화면 완료는 조회가 실패해도 현재 상태를 돌려준다.
        }
        return current(paymentId);
    }

    PaymentCancelAcceptance acceptCancellation(long memberId, String paymentId) {
        throw new UnsupportedOperationException("not implemented");
    }

    PaymentCancelAcceptance acceptCancellation(long memberId, String paymentId, LocalDateTime now) {
        throw new UnsupportedOperationException("not implemented");
    }

    PaymentCancellationResponse cancelAfterAcceptance(long memberId, String paymentId) {
        throw new UnsupportedOperationException("not implemented");
    }

    PaymentStatus confirm(String paymentId) {
        confirm(requirePayment(paymentId));
        return requirePayment(paymentId).status();
    }

    Optional<GatewayPayment.Status> confirm(ChargePayment payment) {
        return confirm(payment, null, () -> true);
    }

    Optional<GatewayPayment.Status> recheck(ChargePayment payment, LocalDateTime now, BooleanSupplier withinDeadline) {
        return confirm(payment, now, withinDeadline);
    }

    private Optional<GatewayPayment.Status> confirm(ChargePayment payment, LocalDateTime recheckAt,
                                                     BooleanSupplier withinDeadline) {
        if (payment.status() == PaymentStatus.REJECTED) {
            return Optional.empty();
        }
        return gateway.findPayment(payment.paymentId()).map(remote -> {
            switch (remote.status()) {
                case PAID -> confirmPaid(payment, remote, recheckAt, withinDeadline);
                case CANCELLED -> {
                    // 확정 가능한 상태에 먼저 관측을 남긴다. 그 사이 REJECTING이 됐다면 아래에서 취소를 마친다.
                    settlement.markFailed(payment, remote);
                    payments.finishRejection(payment.id(), remote.statusChangedAt().atOffset(ZoneOffset.UTC));
                }
                case FAILED, PARTIAL_CANCELLED -> settlement.markFailed(payment, remote);
                case READY, PENDING -> { }
                case UNKNOWN -> throw new PaymentGatewayException("Unrecognized PortOne payment status");
            }
            return remote.status();
        });
    }

    private void confirmPaid(ChargePayment payment, GatewayPayment remote, LocalDateTime recheckAt,
                             BooleanSupplier withinDeadline) {
        boolean newlyRejected = settlement.confirmPaid(payment, remote);
        if (remote.cancellationPending() || !withinDeadline.getAsBoolean()) {
            return;
        }
        if (newlyRejected) {
            requestRejectionCancellation(requirePayment(payment.paymentId()), 0, null);
        } else if (recheckAt != null && payment.status() == PaymentStatus.REJECTING) {
            requestRejectionCancellation(payment, payment.cancelAttempts(), recheckAt);
        }
    }

    private void requestRejectionCancellation(ChargePayment payment, int previousAttempts, LocalDateTime recheckAt) {
        // 확정 트랜잭션이 끝난 뒤 이 단건 갱신을 커밋하고 포트원을 호출한다.
        if (payments.recordCancellationAttempt(payment.id(), previousAttempts, recheckAt) == 0) {
            return;
        }
        int attempts = previousAttempts + 1;
        ChargePayment current = requirePayment(payment.paymentId());
        if (current.status() != PaymentStatus.REJECTING || current.cancelAttempts() != attempts) {
            return;
        }
        Long currentCancellableAmount = payment.rejectReason() == PaymentRejectReason.MISMATCH ? null : payment.amount();
        PaymentCancellationResult result = gateway.cancelPayment(payment.paymentId(), currentCancellableAmount);
        if (result == PaymentCancellationResult.SUCCEEDED) {
            payments.finishRejection(payment.id(), null);
            return;
        }
        if (result == PaymentCancellationResult.REQUEST_ERROR) {
            log.error("Payment {} cancellation request error", payment.paymentId());
        }
        if (attempts >= CANCELLATION_ALERT_ATTEMPTS) {
            log.error("Payment {} cancellation still unresolved after {} attempts", payment.paymentId(), attempts);
        }
    }

    private PaymentCompletionResponse current(String paymentId) {
        ChargePayment payment = requirePayment(paymentId);
        return new PaymentCompletionResponse(paymentId, payment.status(), payment.amount(),
                points.balance(payment.memberId()), payment.rejectReason());
    }

    private ChargePayment requirePayment(String paymentId) {
        if (!PAYMENT_ID.matcher(paymentId).matches()) {
            throw new BusinessException(ErrorCode.PAYMENT_NOT_FOUND);
        }
        return payments.find(paymentId).orElseThrow(() -> new BusinessException(ErrorCode.PAYMENT_NOT_FOUND));
    }
}
