package com.livestream.video;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import org.apache.ibatis.annotations.Mapper;

@Mapper
interface ChatReplayMapper {
    record Target(long broadcastId, Long videoId, Instant endedAt, Instant stoppedAt) {}
    record Cursor(long sentMs, long seq) {}
    record Replay(long videoId, long channelId, Long broadcastId, Instant recordedFrom, long durationMs) {}
    record Range(Replay replay, long originMs, long startMs, long endMs, boolean before, int limit, long delayMs) {}

    Optional<Target> target(long broadcastId);
    Optional<Cursor> last(long videoId);
    Integer lockForSave(long videoId);
    int deleteBatch(long videoId);
    Optional<Replay> replay(long videoId, Long viewerId);
    List<ReplayChatItem> items(Range range);
}
