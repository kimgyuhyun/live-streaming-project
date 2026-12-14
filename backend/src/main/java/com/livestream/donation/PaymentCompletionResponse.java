package com.livestream.donation;

record PaymentCompletionResponse(String paymentId, PaymentStatus status, long amount, long balance,
                                 PaymentRejectReason rejectReason) {
}
