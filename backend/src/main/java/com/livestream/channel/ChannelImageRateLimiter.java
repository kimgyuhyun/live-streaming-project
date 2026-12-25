package com.livestream.channel;

import com.livestream.common.error.BusinessException;
import com.livestream.common.error.ErrorCode;
import com.livestream.common.redis.RedisUnavailable;
import java.util.List;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.stereotype.Component;

// 채널마다 1분에 5번, 24시간에 20번까지 올린다(PRD channel C6). 서버 2대가 같은 수를 센다
@Component
class ChannelImageRateLimiter {

    static final String KEY_PREFIX = "channel:image:rate:";

    private static final Logger log = LoggerFactory.getLogger(ChannelImageRateLimiter.class);
    // Redis 시각으로 재고, 판정과 기록을 한 번에 해 동시에 와도 넘지 않는다. 거절한 요청은 기록하지 않는다
    private static final RedisScript<Long> ACQUIRE = RedisScript.of("""
            local rateKey = KEYS[1]
            local minuteMillis = 60000
            local dayMillis = 86400000
            local maxPerMinute = 5
            local maxPerDay = 20
            local ttlSeconds = 86410
            local time = redis.call('TIME')
            local now = tonumber(time[1]) * 1000 + math.floor(tonumber(time[2]) / 1000)
            redis.call('ZREMRANGEBYSCORE', rateKey, '-inf', '(' .. (now - dayMillis))
            if redis.call('ZCARD', rateKey) >= maxPerDay then return 0 end
            if redis.call('ZCOUNT', rateKey, now - minuteMillis, '+inf') >= maxPerMinute then return 0 end
            redis.call('ZADD', rateKey, now, ARGV[1])
            redis.call('EXPIRE', rateKey, ttlSeconds)
            return 1
            """, Long.class);

    private final StringRedisTemplate redis;

    ChannelImageRateLimiter(StringRedisTemplate redis) {
        this.redis = redis;
    }

    void check(long channelId) {
        Long allowed;
        try {
            allowed = redis.execute(ACQUIRE, List.of(KEY_PREFIX + channelId), UUID.randomUUID().toString());
        } catch (DataAccessException failure) {
            if (!RedisUnavailable.matches(failure)) {
                throw failure;
            }
            // 횟수 제한만 건너뛴다. 크기와 형식은 그대로 검사한다
            log.warn("channel image rate limiter could not reach Redis, allowing upload: {}",
                    failure.getClass().getSimpleName());
            return;
        }
        if (allowed == 0) {
            throw new BusinessException(ErrorCode.IMAGE_RATE_LIMITED);
        }
    }
}
