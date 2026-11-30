package com.livestream.chat;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.livestream.channel.ChannelMapper;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

@Component
class DemoChatBot {

    DemoChatBot(ChannelMapper channelMapper, StringRedisTemplate redis, ObjectMapper objectMapper) {
    }

    void run() {
        throw new UnsupportedOperationException("not implemented");
    }
}
