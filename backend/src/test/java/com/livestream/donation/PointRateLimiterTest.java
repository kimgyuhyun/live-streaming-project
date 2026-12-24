package com.livestream.donation;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.mock;

import io.lettuce.core.RedisCommandExecutionException;
import io.lettuce.core.RedisException;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.RedisSystemException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.RedisScript;

// 횟수를 세는 것은 PointRequestIntegrationTest가 실제 Redis로 본다
class PointRateLimiterTest {

    private final StringRedisTemplate redis = mock(StringRedisTemplate.class);
    private final PointRateLimiter limiter = new PointRateLimiter(redis);

    private void redisFails(RedisSystemException failure) {
        given(redis.execute(any(RedisScript.class), anyList(), any(Object[].class))).willThrow(failure);
    }

    @Nested
    @DisplayName("check")
    class Check {

        @Test
        @DisplayName("should allow the request when Redis rejects commands while disconnected")
        void allowsWhileDisconnected() {
            redisFails(new RedisSystemException("rejected",
                    new RedisException("Currently not connected. Commands are rejected.")));

            assertThatCode(() -> limiter.check(1L, "key")).doesNotThrowAnyException();
        }

        @Test
        @DisplayName("should rethrow the failure when the rate limit script itself is wrong")
        void rethrowsScriptError() {
            RedisSystemException failure = new RedisSystemException("script", new RedisCommandExecutionException("ERR script"));
            redisFails(failure);

            assertThatThrownBy(() -> limiter.check(1L, "key")).isSameAs(failure);
        }
    }
}
