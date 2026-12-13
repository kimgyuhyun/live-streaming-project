package com.livestream.donation;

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
    public void confirmPaid(ChargePayment payment, GatewayPayment remote) {
        if (!payment.status().canCredit()) {
            return;
        }
        if (payment.amount() != remote.amount() || !"KRW".equals(remote.currency())
                || !"TEST".equals(remote.channelType())) {
            if (payments.rejectMismatch(payment.id(), payment.status()) > 0) {
                log.error("Payment {} rejected: MISMATCH", payment.paymentId());
            }
            return;
        }
        if (payments.claimCredit(payment.id(), payment.status()) == 0) {
            return;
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
            return;
        }
        points.insertPaymentCharge(change.getAccountId(), points.nextTransferId(), payment.amount(),
                change.getBalance(), payment.id());
    }

    void markFailed(ChargePayment payment, boolean cancelled) {
        if (payment.status() == PaymentStatus.CREDITED && cancelled && payment.cancelRequestedAt() == null) {
            log.error("Payment {} cancelled externally after credit", payment.paymentId());
        } else if (payments.markFailed(payment.id(), payment.status()) > 0 && cancelled) {
            log.error("Payment {} cancelled externally before credit", payment.paymentId());
        }
    }
}
