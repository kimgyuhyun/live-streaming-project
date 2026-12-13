package com.livestream.donation;

import java.util.List;

enum PaymentStatus {
    READY, FAILED, EXPIRED, CREDITED, CANCELLING, CANCELLED, REJECTING, REJECTED;

    static final List<PaymentStatus> CONFIRMABLE = List.of(READY, FAILED, EXPIRED);

    boolean canCredit() {
        return CONFIRMABLE.contains(this);
    }
}
