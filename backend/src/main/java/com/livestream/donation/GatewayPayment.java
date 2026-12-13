package com.livestream.donation;

record GatewayPayment(Status status, long amount, String currency, String channelType) {

    enum Status {
        PAID, READY, PENDING, FAILED, CANCELLED, PARTIAL_CANCELLED, UNKNOWN
    }
}
