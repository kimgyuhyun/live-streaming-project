package com.livestream.chat;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.livestream.channel.ChannelMapper;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.ThreadLocalRandom;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.stereotype.Component;

@Component
class DemoChatBot {

    private static final String LOCK_KEY = "chat:bot:lock";
    private static final Duration LOCK_TTL = Duration.ofSeconds(4);
    private static final List<String> MESSAGES = List.of(
            "방송에 오신 것을 환영합니다!",
            "오늘도 즐겁게 시청해 주세요.",
            "채팅으로 인사를 나눠 보세요!");
    private static final DefaultRedisScript<Long> PUBLISH_IF_LIVE = new DefaultRedisScript<>("""
            if redis.call('exists', KEYS[1]) == 1 then
                return redis.call('publish', ARGV[1], ARGV[2])
            end
            return 0
            """, Long.class);

    private final ChannelMapper channelMapper;
    private final StringRedisTemplate redis;
    private final ObjectMapper objectMapper;

    DemoChatBot(ChannelMapper channelMapper, StringRedisTemplate redis, ObjectMapper objectMapper) {
        this.channelMapper = channelMapper;
        this.redis = redis;
        this.objectMapper = objectMapper;
    }

    void run() {
        // ViewerCounter와 같이 잠금을 회차 중에 풀지 않고 만료시킨다.
        if (!Boolean.TRUE.equals(redis.opsForValue().setIfAbsent(LOCK_KEY, "1", LOCK_TTL))) {
            return;
        }
        for (long channelId : channelMapper.findDemoChannelIds()) {
            String text = MESSAGES.get(ThreadLocalRandom.current().nextInt(MESSAGES.size()));
            ChatMessage message = new ChatMessage("CHAT", "채팅봇", text, "BOT", System.currentTimeMillis());
            try {
                redis.execute(PUBLISH_IF_LIVE, List.of("chat:live:" + channelId),
                        "chat:" + channelId, objectMapper.writeValueAsString(message));
            } catch (JsonProcessingException e) {
                throw new IllegalStateException("Could not encode chat bot message", e);
            }
        }
    }
}
