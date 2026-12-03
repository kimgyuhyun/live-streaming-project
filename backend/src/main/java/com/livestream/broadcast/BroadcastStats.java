package com.livestream.broadcast;

import java.time.Instant;

record BroadcastStats(Instant startedAt, Integer width, Integer height, Long bitrateKbps, Long viewers,
                      Long peakViewers, Long averageViewers, long chatParticipants) {
}
