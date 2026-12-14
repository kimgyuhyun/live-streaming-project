package com.livestream.donation;

import java.util.Optional;

interface PaymentGateway {

    void preRegister(String paymentId, long amount);

    Optional<GatewayPayment> findPayment(String paymentId);

    PaymentCancellationResult cancelPayment(String paymentId, Long currentCancellableAmount);
}
