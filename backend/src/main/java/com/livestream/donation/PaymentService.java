package com.livestream.donation;

import com.livestream.common.error.BusinessException;
import com.livestream.common.error.ErrorCode;
import java.util.Optional;
import java.util.UUID;
import java.util.regex.Pattern;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

@Service
class PaymentService {

    private static final Pattern PAYMENT_ID = Pattern.compile("[a-f0-9]{32}");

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

    Optional<GatewayPayment.Status> confirm(String paymentId) {
        return confirm(requirePayment(paymentId));
    }

    private Optional<GatewayPayment.Status> confirm(ChargePayment payment) {
        return gateway.findPayment(payment.paymentId()).map(remote -> {
            switch (remote.status()) {
                case PAID -> settlement.confirmPaid(payment, remote);
                case FAILED, CANCELLED, PARTIAL_CANCELLED -> settlement.markFailed(payment, remote);
                case READY, PENDING -> { }
                case UNKNOWN -> throw new PaymentGatewayException("Unrecognized PortOne payment status");
            }
            return remote.status();
        });
    }

    private PaymentCompletionResponse current(String paymentId) {
        ChargePayment payment = requirePayment(paymentId);
        return new PaymentCompletionResponse(paymentId, payment.status(), payment.amount(), points.balance(payment.memberId()));
    }

    private ChargePayment requirePayment(String paymentId) {
        if (!PAYMENT_ID.matcher(paymentId).matches()) {
            throw new BusinessException(ErrorCode.PAYMENT_NOT_FOUND);
        }
        return payments.find(paymentId).orElseThrow(() -> new BusinessException(ErrorCode.PAYMENT_NOT_FOUND));
    }
}
