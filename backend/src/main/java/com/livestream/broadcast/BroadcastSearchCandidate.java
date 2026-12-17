package com.livestream.broadcast;

import java.time.LocalDateTime;

record BroadcastSearchCandidate(long broadcastId, LocalDateTime startedAt) {
}
