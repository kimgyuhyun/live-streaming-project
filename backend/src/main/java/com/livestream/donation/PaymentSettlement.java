package com.livestream.donation;

import com.livestream.common.error.BusinessException;
import com.livestream.common.error.ErrorCode;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
class PaymentSettlement {

    private static final Logger log = LoggerFactory.getLogger(PaymentSettlement.class);

    private final ChargePaymentMapper payments;
    private final PointMapper points;

    PaymentSettlement(ChargePaymentMapper payments, PointMapper points) {
        this.payments = payments;
        this.points = points;
    }

    @Transactional
    public boolean confirmPaid(ChargePayment payment, GatewayPayment remote) {
        if (!payment.status().canCredit()) {
            return false;
        }
        OffsetDateTime changedAt = remote.statusChangedAt().atOffset(ZoneOffset.UTC);
        if (payment.amount() != remote.amount() || !"KRW".equals(remote.currency())
                || !"TEST".equals(remote.channelType())) {
            if (payments.rejectMismatch(payment.id(), changedAt, PaymentStatus.CONFIRMABLE) > 0) {
                log.error("Payment {} rejected: MISMATCH", payment.paymentId());
                return true;
            }
            return false;
        }
        if (payments.claimCredit(payment.id(), changedAt, PaymentStatus.CONFIRMABLE) == 0) {
            return false;
        }
        try {
            points.createHoldAccountIfAbsent(payment.memberId());
        } catch (DuplicateKeyException alreadyCreated) {
            // 같은 회원의 다른 충전이 보유 계정을 만들었다.
        }
        HoldChange change = new HoldChange(payment.memberId(), payment.amount());
        points.addToHold(change);
        if (change.getBalance() == null) {
            payments.rejectLimit(payment.id());
            log.error("Payment {} rejected: LIMIT", payment.paymentId());
            return true;
        }
        points.insertPaymentCharge(change.getAccountId(), points.nextTransferId(), payment.amount(),
                change.getBalance(), payment.id());
        return false;
    }

    @Transactional
    public boolean reserveCancellation(ChargePayment payment, LocalDateTime now) {
        if (payments.startMemberCancellation(payment, now) == 0) {
            return false;
        }
        if (points.reserveHold(payment.memberId(), payment.amount()) == 0) {
            throw new BusinessException(ErrorCode.CHARGE_CANCEL_POINTS_USED);
        }
        return true;
    }

    @Transactional
    public void finishCancellation(ChargePayment payment, OffsetDateTime gatewayChangedAt) {
        if (payments.finishMemberCancellation(payment, gatewayChangedAt) == 0) {
            // 보류 해제와 엇갈렸다면 현재 결제 상태에 이미 확인한 환불을 적용한다.
            ChargePayment current = payments.lockForCancellation(payment.id()).orElse(null);
            if (current == null || current.cancelRequestedAt() == null
                    || (current.status() != PaymentStatus.CANCELLING && current.status() != PaymentStatus.CREDITED)
                    || payments.finishMemberCancellation(current, gatewayChangedAt) == 0) {
                return;
            }
            payment = current;
        }
        HoldChange change = new HoldChange(payment.memberId(), payment.amount());
        if (payment.status() == PaymentStatus.CANCELLING) {
            points.subtractReservedHold(change);
            if (change.getBalance() == null) {
                throw new IllegalStateException("Cancellation hold is missing for payment " + payment.paymentId());
            }
        } else {
            points.subtractFromHold(change);
            if (change.getBalance() == null) {
                throw new BusinessException(ErrorCode.CHARGE_CANCEL_POINTS_USED);
            }
        }
        points.insertPaymentCancellation(change.getAccountId(), points.nextTransferId(), -payment.amount(),
                change.getBalance(), payment.id());
    }

    @Transactional
    public void rejectCancellation(ChargePayment payment) {
        rejectCancellation(payment, payments.databaseNow());
    }

    @Transactional
    public void rejectCancellation(ChargePayment payment, LocalDateTime now) {
        if (payments.declineMemberCancellation(payment, now) == 0) {
            return;
        }
        if (points.releaseHold(payment.memberId(), payment.amount()) == 0) {
            throw new IllegalStateException("Cancellation hold is missing for payment " + payment.paymentId());
        }
    }

    @Transactional
    public void markFailed(ChargePayment payment, GatewayPayment remote) {
        boolean cancelled = remote.status() != GatewayPayment.Status.FAILED;
        if (payment.status() == PaymentStatus.CREDITED && cancelled && payment.cancelRequestedAt() == null) {
            log.error("Payment {} cancelled externally after credit", payment.paymentId());
        }
        if (!payment.status().canCredit()) {
            return;
        }
        OffsetDateTime changedAt = remote.statusChangedAt().atOffset(ZoneOffset.UTC);
        if (payments.markFailed(payment.id(), changedAt, PaymentStatus.CONFIRMABLE) == 0) {
            // FAILED를 유지해도 더 최근의 관측 시각은 늦은 PAID를 막는다.
            payments.recordFailedObservation(payment.id(), changedAt);
        } else if (cancelled) {
            log.error("Payment {} cancelled externally before credit", payment.paymentId());
        }
    }
}
