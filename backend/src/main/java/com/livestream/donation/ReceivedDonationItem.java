package com.livestream.donation;

import java.time.OffsetDateTime;

record ReceivedDonationItem(long id, OffsetDateTime donatedAt, String donorNickname, long amount, String message) {
}
