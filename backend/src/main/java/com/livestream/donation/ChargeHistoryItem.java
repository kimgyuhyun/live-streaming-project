package com.livestream.donation;

import java.time.OffsetDateTime;

record ChargeHistoryItem(long id, OffsetDateTime chargedAt, long amount, long balanceAfter) {
}
