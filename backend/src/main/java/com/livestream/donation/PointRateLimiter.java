package com.livestream.donation;

import com.livestream.common.error.BusinessException;
import com.livestream.common.error.ErrorCode;
import com.livestream.common.redis.RedisUnavailable;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.stereotype.Component;

@Component
class PointRateLimiter {

    private static final Logger log = LoggerFactory.getLogger(PointRateLimiter.class);
    private static final String RATE_KEY_PREFIX = "point:rate:";
    // #66과 같은 Redis 시각·정렬 집합으로 두 서버에서도 직전 1분의 판정과 기록을 함께 한다.
    private static final RedisScript<Long> ACQUIRE = RedisScript.of("""
            local rateKey = KEYS[1]
            local windowMillis = 60000
            local maxRequests = 30
            local ttlSeconds = 70
            local time = redis.call('TIME')
            local now = tonumber(time[1]) * 1000 + math.floor(tonumber(time[2]) / 1000)
            redis.call('ZREMRANGEBYSCORE', rateKey, '-inf', '(' .. (now - windowMillis))
            -- 아직 집계 중인 요청이 처리권을 다시 얻어도 처음 기록을 유지한다.
            if redis.call('ZSCORE', rateKey, ARGV[1]) then return 1 end
            if redis.call('ZCARD', rateKey) >= maxRequests then return 0 end
            redis.call('ZADD', rateKey, now, ARGV[1])
            redis.call('EXPIRE', rateKey, ttlSeconds)
            return 1
            """, Long.class);

    private final StringRedisTemplate redis;

    PointRateLimiter(StringRedisTemplate redis) {
        this.redis = redis;
    }

    void check(long memberId, String requestKey) {
        Long allowed;
        try {
            allowed = redis.execute(ACQUIRE, List.of(RATE_KEY_PREFIX + memberId), requestKey);
        } catch (DataAccessException failure) {
            if (!RedisUnavailable.matches(failure)) {
                throw failure;
            }
            // 횟수 제한만 건너뛴다. 포인트의 정합성은 DB 트랜잭션이 지킨다.
            log.warn("point rate limiter could not reach Redis, allowing request: {}",
                    failure.getClass().getSimpleName());
            return;
        }
        if (allowed == 0) {
            throw new BusinessException(ErrorCode.POINT_RATE_LIMITED);
        }
    }
}
