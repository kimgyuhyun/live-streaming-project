package com.livestream.member;

import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

// 같은 state로 돌아온 요청 중 하나만 회사로 보낸다(PRD member M5).
// 세션의 변경은 응답할 때 저장된다. 회사의 답을 기다리는 동안 다시 온 요청은 세션만 보고는 막지 못한다
@Component
class SocialReturnClaim {

    private static final String KEY_PREFIX = "social:return:";

    private final StringRedisTemplate redis;

    SocialReturnClaim(StringRedisTemplate redis) {
        this.redis = redis;
    }

    // 이미 쓴 state면 false. 진행 중인 요청은 10분까지만 받으므로 그 뒤에는 표시가 없어도 된다
    boolean claim(String state) {
        return Boolean.TRUE.equals(
                redis.opsForValue().setIfAbsent(KEY_PREFIX + state, "1", SocialLoginService.PENDING_LIMIT));
    }
}
