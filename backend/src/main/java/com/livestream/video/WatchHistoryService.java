package com.livestream.video;

import com.livestream.common.error.BusinessException;
import com.livestream.common.error.ErrorCode;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
class WatchHistoryService {
    private static final int PAGE_SIZE = 20;
    private final VideoMapper mapper;

    WatchHistoryService(VideoMapper mapper) {
        this.mapper = mapper;
    }

    @Transactional
    public void save(long memberId, long videoId, int positionSeconds) {
        if (positionSeconds < 0) throw new BusinessException(ErrorCode.INVALID_INPUT);
        // 같은 회원의 두 기기가 동시에 저장해도 MERGE와 오래된 기록 정리를 한 번씩 끝낸다.
        mapper.lockMember(memberId);
        int duration = mapper.watchableDuration(videoId, memberId)
                .orElseThrow(() -> new BusinessException(ErrorCode.VIDEO_NOT_FOUND));
        mapper.savePosition(memberId, videoId, Math.min(positionSeconds, duration));
        mapper.trimHistory(memberId);
    }

    HistoryPage list(long memberId, int offset) {
        if (offset < 0) throw new BusinessException(ErrorCode.INVALID_INPUT);
        var rows = mapper.history(memberId, offset);
        var items = rows.stream().limit(PAGE_SIZE)
                .map(row -> new HistoryItem(VideoItem.from(row), row.positionSeconds(), row.watchedAt()))
                .toList();
        return new HistoryPage(items, rows.size() > PAGE_SIZE);
    }

    void remove(long memberId, long videoId) {
        mapper.removeHistory(memberId, videoId);
    }

    void clear(long memberId) {
        mapper.clearHistory(memberId);
    }
}
