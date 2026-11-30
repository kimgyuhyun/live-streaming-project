package com.livestream.chat;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.livestream.member.Member;
import com.livestream.member.MemberMapper;
import java.util.Objects;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;

@Service
public class ChatService {

    private static final String NICKNAME_KEY_PREFIX = "member:nickname:";
    private static final String LIVE_CHANNEL_KEY_PREFIX = "chat:live:";

    private final MemberMapper memberMapper;
    private final StringRedisTemplate redis;
    private final ObjectMapper objectMapper;

    public ChatService(MemberMapper memberMapper, StringRedisTemplate redis, ObjectMapper objectMapper) {
        this.memberMapper = memberMapper;
        this.redis = redis;
        this.objectMapper = objectMapper;
    }

    public boolean isLive(long channelId) {
        return Boolean.TRUE.equals(redis.hasKey(LIVE_CHANNEL_KEY_PREFIX + channelId));
    }

    public void send(long channelId, Long memberId, String text) {
        String nickname = redis.opsForValue().get(NICKNAME_KEY_PREFIX + memberId);
        if (nickname == null) {
            Member member = memberMapper.findById(Objects.requireNonNull(memberId)).orElseThrow();
            nickname = member.getNickname();
            redis.opsForValue().set(NICKNAME_KEY_PREFIX + memberId, nickname);
        }

        ChatMessage message = new ChatMessage("CHAT", nickname, text, null, System.currentTimeMillis());
        try {
            redis.convertAndSend("chat:" + channelId, objectMapper.writeValueAsString(message));
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Could not encode chat message", e);
        }
    }
}
