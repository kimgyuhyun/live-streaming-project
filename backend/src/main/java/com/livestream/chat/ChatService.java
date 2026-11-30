package com.livestream.chat;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.livestream.member.Member;
import com.livestream.member.MemberMapper;
import java.util.Objects;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;
import org.springframework.session.FindByIndexNameSessionRepository;
import org.springframework.session.Session;

@Service
public class ChatService {

    private static final String NICKNAME_KEY_PREFIX = "member:nickname:";
    private static final String LIVE_CHANNEL_KEY_PREFIX = "chat:live:";
    private static final DefaultRedisScript<Long> SEND_SCRIPT = new DefaultRedisScript<>("""
            if redis.call('exists', KEYS[1]) == 0 then return 0 end
            if redis.call('exists', KEYS[2]) == 0 then return 1 end
            local nickname = redis.call('get', KEYS[3])
            if not nickname then return 2 end
            local badge = cjson.null
            if ARGV[4] == 'true' then badge = 'STREAMER' end
            local message = cjson.encode({type='CHAT', nickname=nickname, text=ARGV[2], badge=badge,
                sentAt=tonumber(ARGV[3])})
            redis.call('publish', ARGV[1], message)
            return 3
            """, Long.class);

    private final MemberMapper memberMapper;
    private final StringRedisTemplate redis;
    private final ObjectMapper objectMapper;
    private final FindByIndexNameSessionRepository<? extends Session> sessionRepository;

    public ChatService(MemberMapper memberMapper, StringRedisTemplate redis, ObjectMapper objectMapper,
                       FindByIndexNameSessionRepository<? extends Session> sessionRepository) {
        this.memberMapper = memberMapper;
        this.redis = redis;
        this.objectMapper = objectMapper;
        this.sessionRepository = sessionRepository;
    }

    void send(long channelId, Long memberId, String text) {
        String nickname = redis.opsForValue().get(NICKNAME_KEY_PREFIX + memberId);
        if (nickname == null) {
            Member member = memberMapper.findById(Objects.requireNonNull(memberId)).orElseThrow();
            nickname = member.getNickname();
            redis.opsForValue().set(NICKNAME_KEY_PREFIX + memberId, nickname);
        }
        publish(channelId, nickname, text);
    }

    public ChatSendResult send(long channelId, long memberId, String sessionId, String text, boolean streamer) {
        if (sessionRepository.findById(sessionId) == null) {
            return ChatSendResult.LOGIN_REQUIRED;
        }

        String nicknameKey = NICKNAME_KEY_PREFIX + memberId;
        Long result = sendScript(channelId, sessionId, nicknameKey, text, streamer);
        if (result != null && result == 2) {
            Member member = memberMapper.findById(memberId).orElseThrow();
            redis.opsForValue().set(nicknameKey, member.getNickname());
            result = sendScript(channelId, sessionId, nicknameKey, text, streamer);
        }
        if (result == null || result == 0) {
            return ChatSendResult.LOGIN_REQUIRED;
        }
        if (result == 1) {
            return ChatSendResult.BROADCAST_ENDED;
        }
        return ChatSendResult.SENT;
    }

    private Long sendScript(long channelId, String sessionId, String nicknameKey, String text, boolean streamer) {
        return redis.execute(SEND_SCRIPT,
                java.util.List.of("spring:session:sessions:" + sessionId,
                        LIVE_CHANNEL_KEY_PREFIX + channelId, nicknameKey),
                "chat:" + channelId, text, String.valueOf(System.currentTimeMillis()), String.valueOf(streamer));
    }

    private void publish(long channelId, String nickname, String text) {

        ChatMessage message = new ChatMessage("CHAT", nickname, text, null, System.currentTimeMillis());
        try {
            redis.convertAndSend("chat:" + channelId, objectMapper.writeValueAsString(message));
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Could not encode chat message", e);
        }
    }
}
