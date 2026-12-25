package com.livestream.channel;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

import io.lettuce.core.RedisException;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.RedisSystemException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.RedisScript;

// 횟수를 세는 것은 ChannelImageIntegrationTest가 실제 Redis로 본다
class ChannelImageRateLimiterTest {

    @Nested
    @DisplayName("ChannelImageRateLimiter.check")
    class Check {

        @Test
        @DisplayName("should allow the upload when Redis cannot be reached")
        void allowsWithoutRedis() {
            StringRedisTemplate redis = mock(StringRedisTemplate.class);
            given(redis.execute(any(RedisScript.class), anyList(), any(Object[].class)))
                    .willThrow(new RedisSystemException("rejected",
                            new RedisException("Currently not connected. Commands are rejected.")));

            assertThatCode(() -> new ChannelImageRateLimiter(redis).check(7L)).doesNotThrowAnyException();

            verify(redis).execute(any(RedisScript.class), anyList(), any(Object[].class));
        }
    }
}
