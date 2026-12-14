package com.livestream.donation;

import java.time.Instant;

record GatewayPayment(Status status, long amount, String currency, String channelType, Instant statusChangedAt,
                      boolean cancellationPending) {

    GatewayPayment(Status status, long amount, String currency, String channelType, Instant statusChangedAt) {
        this(status, amount, currency, channelType, statusChangedAt, false);
    }

    enum Status {
        PAID, READY, PENDING, FAILED, CANCELLED, PARTIAL_CANCELLED, UNKNOWN
    }
}
