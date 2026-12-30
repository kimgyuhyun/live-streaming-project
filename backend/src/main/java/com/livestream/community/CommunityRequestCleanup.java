package com.livestream.community;

import java.util.concurrent.TimeUnit;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

@Service
class CommunityRequestCleanup {
    private final CommunityPostMapper mapper;

    CommunityRequestCleanup(CommunityPostMapper mapper) {
        this.mapper = mapper;
    }

    @Scheduled(fixedDelay = 1, initialDelay = 1, timeUnit = TimeUnit.HOURS)
    void cleanup() {
        var now = mapper.now();
        while (mapper.clearTimes(now) == 1000) {
            // 삭제한 글의 최초 등록 번호는 남기고 만료된 성공 시각만 비운다.
        }
        while (mapper.purgeExpired(now) == 1000) {
            // 만료된 수정·거절 기록만 한 묶음씩 확정한다.
        }
    }
}
