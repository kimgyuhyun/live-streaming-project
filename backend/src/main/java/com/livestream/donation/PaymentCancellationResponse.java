package com.livestream.donation;

record PaymentCancellationResponse(String paymentId, PaymentStatus status, long amount, long balance) {
}
