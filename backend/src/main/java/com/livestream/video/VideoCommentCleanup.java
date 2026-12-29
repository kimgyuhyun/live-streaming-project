package com.livestream.video;

import java.util.concurrent.TimeUnit;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

@Service
class VideoCommentCleanup {
    private final VideoCommentMapper mapper;

    VideoCommentCleanup(VideoCommentMapper mapper) {
        this.mapper = mapper;
    }

    @Scheduled(fixedDelay = 1, initialDelay = 1, timeUnit = TimeUnit.HOURS)
    void sweep() {
        var now = mapper.now();
        while (mapper.purgeExpired(now) == 1000) {
            // 동시에 돌더라도 기준 시각에 이미 만료된 행만 한 묶음씩 확정한다.
        }
    }
}
