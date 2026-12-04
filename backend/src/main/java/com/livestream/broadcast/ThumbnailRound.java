package com.livestream.broadcast;

import java.nio.file.Path;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import org.springframework.data.redis.core.StringRedisTemplate;

class ThumbnailRound {

    ThumbnailRound(BroadcastMapper broadcastMapper, StringRedisTemplate redis, ThumbnailFiles files) {
    }

    Optional<RoundResult> run() {
        throw new UnsupportedOperationException("not implemented");
    }

    List<LiveBroadcast> selectTargets(List<LiveBroadcast> live, Instant now) {
        throw new UnsupportedOperationException("not implemented");
    }

    List<String> ffmpegCommand(long channelId, Path output) {
        throw new UnsupportedOperationException("not implemented");
    }

    boolean captureFrame(long channelId, Path output) {
        throw new UnsupportedOperationException("not implemented");
    }

    record RoundResult(int targets, int successes, int failures, long elapsedMs) {
    }
}
