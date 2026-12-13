package com.livestream.donation;

enum PaymentStatus {
    READY, FAILED, EXPIRED, CREDITED, CANCELLING, CANCELLED, REJECTING, REJECTED;

    boolean canCredit() {
        return this == READY || this == FAILED || this == EXPIRED;
    }
}
