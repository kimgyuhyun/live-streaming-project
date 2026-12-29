package com.livestream.video;

import com.livestream.common.error.BusinessException;
import com.livestream.common.error.ErrorCode;
import java.util.ArrayList;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

@Service
class ReplayChatService {
    private static final int PAGE_LIMIT = 1000;
    private final ChatReplayMapper mapper;
    private final long delayMs;

    ReplayChatService(ChatReplayMapper mapper, @Value("${app.video.chat-delay-ms}") long delayMs) {
        this.mapper = mapper;
        this.delayMs = delayMs;
    }

    ReplayChatPage chat(long videoId, Long viewerId, long fromMs, boolean withBefore) {
        if (fromMs < 0) throw new BusinessException(ErrorCode.INVALID_INPUT);
        var replay = mapper.replay(videoId, viewerId).orElseThrow(() -> new BusinessException(ErrorCode.VIDEO_NOT_FOUND));
        long duration = replay.durationMs();
        var items = new ArrayList<ReplayChatItem>();
        if (replay.broadcastId() == null || replay.recordedFrom() == null || duration == 0) {
            return new ReplayChatPage(items, duration, false);
        }
        long origin = replay.recordedFrom().toEpochMilli();
        long from = Math.min(fromMs, duration);
        long until = Math.min(from + 60000, duration);
        long start = from == 0 ? origin : origin + delayMs + from;
        long end = origin + delayMs + until;
        if (withBefore && from > 0 && fromMs <= duration) {
            var before = mapper.items(new ChatReplayMapper.Range(replay, origin, origin, start, true, 50, delayMs));
            items.addAll(before.reversed());
        }
        if (from < duration) {
            var page = mapper.items(new ChatReplayMapper.Range(replay, origin, start, end, false, PAGE_LIMIT + 1, delayMs));
            int size = page.size();
            if (size > PAGE_LIMIT) {
                size = PAGE_LIMIT;
                until = page.get(PAGE_LIMIT).atMs();
                while (size > 0 && page.get(size - 1).atMs() == until) size--;
                // 같은 위치만으로 한 페이지가 차면 다음 요청이 그 위치를 벗어나야 한다.
                if (size == 0) {
                    size = PAGE_LIMIT;
                    until++;
                }
            }
            items.addAll(page.subList(0, size));
        }
        boolean hasAny = !items.isEmpty() || !mapper.items(new ChatReplayMapper.Range(
                replay, origin, origin, origin + delayMs + duration, false, 1, delayMs)).isEmpty();
        return new ReplayChatPage(items, until, hasAny);
    }
}
