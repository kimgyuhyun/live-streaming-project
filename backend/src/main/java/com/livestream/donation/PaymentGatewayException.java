package com.livestream.donation;

final class PaymentGatewayException extends RuntimeException {

    PaymentGatewayException(String message) {
        super(message);
    }
}
