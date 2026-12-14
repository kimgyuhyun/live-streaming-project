package com.livestream.donation;

import java.time.OffsetDateTime;

record ChargeHistoryItem(String id, OffsetDateTime chargedAt, long amount, Long balanceAfter,
                         String paymentId, String method, String status, boolean cancellable, boolean cancelFailed) {
}
