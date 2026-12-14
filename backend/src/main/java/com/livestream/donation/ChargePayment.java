package com.livestream.donation;

import java.time.LocalDateTime;

record ChargePayment(long id, String paymentId, long memberId, long amount, PaymentStatus status,
                     LocalDateTime registeredAt, LocalDateTime cancelRequestedAt, PaymentRejectReason rejectReason,
                     int cancelAttempts, LocalDateTime creditedAt, LocalDateTime cancelFailedAt) {
}
