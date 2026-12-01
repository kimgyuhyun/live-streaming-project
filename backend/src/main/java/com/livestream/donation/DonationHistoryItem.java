package com.livestream.donation;

import java.time.OffsetDateTime;

record DonationHistoryItem(long id, OffsetDateTime donatedAt, long amount, long channelId,
                           String channelName, String message) {
}
