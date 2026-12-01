package com.livestream.donation;

import java.util.OptionalLong;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

// 24시간 지난 요청 기록 지우기(#74). 잠금을 잡은 한 대만 지운다
@Component
class PointRequestPurger {

    // 이번 회차 잠금(SET NX). 서버 2대 중 잡은 쪽만 지운다
    static final String LOCK_KEY = "point-request:purge:lock";

    private final PointRequestMapper pointRequestMapper;
    private final StringRedisTemplate redis;

    PointRequestPurger(PointRequestMapper pointRequestMapper, StringRedisTemplate redis) {
        this.pointRequestMapper = pointRequestMapper;
        this.redis = redis;
    }

    // 잠금을 못 잡으면 empty, 잡았으면 지운 행 수
    OptionalLong purge() {
        throw new UnsupportedOperationException("not implemented");
    }
}
