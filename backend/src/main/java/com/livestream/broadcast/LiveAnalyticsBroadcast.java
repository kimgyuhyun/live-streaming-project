package com.livestream.broadcast;

import java.time.Instant;

record LiveAnalyticsBroadcast(long broadcastId, Instant startedAt, Instant endedAt, long durationSeconds,
                              long donationCount, long donationPoints, Long peakViewers, Long averageViewers,
                              Long watchSeconds, Long chatParticipants) {
}
