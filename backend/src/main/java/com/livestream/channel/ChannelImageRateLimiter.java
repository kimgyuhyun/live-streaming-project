package com.livestream.channel;

import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

@Component
class ChannelImageRateLimiter {

    static final String KEY_PREFIX = "channel:image:rate:";

    private final StringRedisTemplate redis;

    ChannelImageRateLimiter(StringRedisTemplate redis) {
        this.redis = redis;
    }

    void check(long channelId) {
        throw new UnsupportedOperationException("not implemented");
    }
}
