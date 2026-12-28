package com.livestream.video;

import com.livestream.common.error.BusinessException;
import com.livestream.common.error.ErrorCode;
import com.livestream.common.redis.RedisUnavailable;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.stereotype.Component;

@Component
class UploadRateLimiter {
    private static final Logger log = LoggerFactory.getLogger(UploadRateLimiter.class);
    private static final String PREFIX = "video:upload:rate:";
    private static final RedisScript<Long> ACQUIRE = RedisScript.of("""
            local time = redis.call('TIME')
            local now = tonumber(time[1]) * 1000 + math.floor(tonumber(time[2]) / 1000)
            redis.call('ZREMRANGEBYSCORE', KEYS[1], '-inf', now - 86400000)
            if redis.call('ZCARD', KEYS[1]) >= 10 then return 0 end
            redis.call('ZADD', KEYS[1], now, ARGV[1])
            redis.call('EXPIRE', KEYS[1], 86410)
            return 1
            """, Long.class);

    private final StringRedisTemplate redis;

    UploadRateLimiter(StringRedisTemplate redis) {
        this.redis = redis;
    }

    Optional<String> acquire(long channelId) {
        String token = UUID.randomUUID().toString();
        try {
            if (redis.execute(ACQUIRE, List.of(PREFIX + channelId), token) == 0) {
                throw new BusinessException(ErrorCode.VIDEO_UPLOAD_LIMITED);
            }
            return Optional.of(token);
        } catch (DataAccessException failure) {
            if (!RedisUnavailable.matches(failure)) throw failure;
            log.warn("업로드 횟수 확인 실패 cause={}", failure.getClass().getSimpleName());
            return Optional.empty();
        }
    }

    void release(long channelId, String token) {
        try {
            redis.opsForZSet().remove(PREFIX + channelId, token);
        } catch (DataAccessException failure) {
            log.warn("업로드 횟수 복구 실패 cause={}", failure.getClass().getSimpleName());
        }
    }
}
