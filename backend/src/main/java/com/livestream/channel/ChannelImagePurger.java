package com.livestream.channel;

import java.util.OptionalInt;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

@Component
class ChannelImagePurger {

    static final String LOCK_KEY = "channel:image:purge:lock";

    private final ChannelMapper channelMapper;
    private final ChannelImageFiles files;
    private final StringRedisTemplate redis;

    ChannelImagePurger(ChannelMapper channelMapper, ChannelImageFiles files, StringRedisTemplate redis) {
        this.channelMapper = channelMapper;
        this.files = files;
        this.redis = redis;
    }

    OptionalInt purge() {
        throw new UnsupportedOperationException("not implemented");
    }
}
