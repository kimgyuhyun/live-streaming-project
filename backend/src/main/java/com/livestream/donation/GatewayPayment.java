package com.livestream.donation;

import java.time.Instant;

record GatewayPayment(Status status, long amount, String currency, String channelType, Instant statusChangedAt) {

    GatewayPayment(Status status, long amount, String currency, String channelType) {
        this(status, amount, currency, channelType, null);
    }

    enum Status {
        PAID, READY, PENDING, FAILED, CANCELLED, PARTIAL_CANCELLED, UNKNOWN
    }
}
