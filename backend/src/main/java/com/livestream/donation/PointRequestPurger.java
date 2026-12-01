package com.livestream.donation;

import java.time.Duration;
import java.util.OptionalLong;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

// 24시간 지난 요청 기록 지우기(#74, PRD 작은 결정). 서버 2대가 각자 돌려도 잠금을 잡은 한 대만 지운다
@Component
class PointRequestPurger {

    // 이번 회차 잠금(SET NX). 서버 2대 중 잡은 쪽만 지운다
    static final String LOCK_KEY = "point-request:purge:lock";
    // 1시간 주기보다 짧게. 풀지 않는다 — 다 지운 뒤 풀면 다른 서버가 같은 시간대에 또 돈다
    static final Duration LOCK_TTL = Duration.ofMinutes(50);
    static final int BATCH_SIZE = 1_000;

    private final PointRequestMapper pointRequestMapper;
    private final StringRedisTemplate redis;

    PointRequestPurger(PointRequestMapper pointRequestMapper, StringRedisTemplate redis) {
        this.pointRequestMapper = pointRequestMapper;
        this.redis = redis;
    }

    // 잠금을 못 잡으면 empty, 잡았으면 지운 행 수. 1,000행씩 각자 커밋한다(긴 트랜잭션을 만들지 않는다)
    OptionalLong purge() {
        if (!Boolean.TRUE.equals(redis.opsForValue().setIfAbsent(LOCK_KEY, "1", LOCK_TTL))) {
            return OptionalLong.empty();
        }
        long deleted = 0;
        int batch;
        do {
            batch = pointRequestMapper.deleteOlderThanDayBatch();
            deleted += batch;
        } while (batch == BATCH_SIZE);
        return OptionalLong.of(deleted);
    }
}
