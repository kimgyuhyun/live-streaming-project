package com.livestream.donation;

import io.portone.sdk.server.payment.PaymentClient;

final class PortOneCancellation {

    private PortOneCancellation() {
    }

    static PaymentCancellationResult cancel(PaymentClient client, String paymentId, Long currentCancellableAmount) {
        throw new UnsupportedOperationException("not implemented");
    }
}
