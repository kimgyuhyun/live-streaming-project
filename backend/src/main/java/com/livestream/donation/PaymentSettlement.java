package com.livestream.donation;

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

    public void finishCancellation(ChargePayment payment, java.time.OffsetDateTime gatewayChangedAt) {
        throw new UnsupportedOperationException("not implemented");
    }

    public void rejectCancellation(ChargePayment payment) {
        throw new UnsupportedOperationException("not implemented");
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
