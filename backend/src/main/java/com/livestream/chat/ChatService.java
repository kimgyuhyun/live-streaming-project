package com.livestream.chat;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.livestream.member.Member;
import com.livestream.member.MemberMapper;
import com.livestream.member.MemberService;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;
import org.springframework.session.FindByIndexNameSessionRepository;
import org.springframework.session.Session;

@Service
public class ChatService {

    private static final Logger log = LoggerFactory.getLogger(ChatService.class);
    private static final String NICKNAME_KEY_PREFIX = "member:nickname:";
    private static final String LIVE_CHANNEL_KEY_PREFIX = "chat:live:";
    private static final String PARTICIPANTS_KEY_PREFIX = "chat:participants:";
    private static final String RATE_KEY_PREFIX = "chat:rate:";
    private static final DefaultRedisScript<Long> SEND_SCRIPT = new DefaultRedisScript<>("""
            if redis.call('exists', KEYS[1]) == 0 then return 0 end
            if redis.call('exists', KEYS[2]) == 0 then return 1 end
            local nickname = redis.call('get', KEYS[3])
            if not nickname then
                if ARGV[7] == '' then return 2 end
                -- DB에서 읽은 닉네임은 캐시가 비었을 때만 쓴다. 그사이 변경이 쓴 새 닉네임을 덮지 않는다
                nickname = ARGV[7]
                redis.call('SET', KEYS[3], nickname, 'EX', ARGV[8])
            end
            local rateKey = KEYS[4]
            local time = redis.call('TIME')
            local now = tonumber(time[1]) * 1000 + math.floor(tonumber(time[2]) / 1000)
            redis.call('ZREMRANGEBYSCORE', rateKey, '-inf', '(' .. (now - 5000))
            if redis.call('ZCARD', rateKey) >= 5 then return 4 end
            local badge = cjson.null
            if ARGV[4] == 'true' then badge = 'STREAMER' end
            local message = cjson.encode({type='CHAT', nickname=nickname, text=ARGV[2], badge=badge,
                sentAt=tonumber(ARGV[3])})
            redis.call('ZADD', rateKey, now, ARGV[5])
            redis.call('EXPIRE', rateKey, 10)
            redis.call('SADD', KEYS[5], ARGV[6])
            redis.call('publish', ARGV[1], message)
            return 3
            """, Long.class);

    private final MemberMapper memberMapper;
    private final StringRedisTemplate redis;
    private final ObjectMapper objectMapper;
    private final FindByIndexNameSessionRepository<? extends Session> sessionRepository;

    public ChatService(MemberMapper memberMapper, StringRedisTemplate redis, ObjectMapper objectMapper,
                       FindByIndexNameSessionRepository<? extends Session> sessionRepository,
                       ChatRestrictionMapper restrictionMapper) {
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
            redis.opsForValue().setIfAbsent(NICKNAME_KEY_PREFIX + memberId, nickname, MemberService.NICKNAME_CACHE_TTL);
        }
        publish(channelId, nickname, text);
    }

    public ChatSendResult send(long channelId, long memberId, String sessionId, String text, boolean streamer) {
        if (sessionRepository.findById(sessionId) == null) {
            return ChatSendResult.LOGIN_REQUIRED;
        }

        Long result = sendScript(channelId, memberId, sessionId, text, streamer, "");
        if (result != null && result == 2) {
            Member member = memberMapper.findById(memberId).orElseThrow();
            result = sendScript(channelId, memberId, sessionId, text, streamer, member.getNickname());
        }
        if (result == null || result == 0) {
            return ChatSendResult.LOGIN_REQUIRED;
        }
        if (result == 1) {
            return ChatSendResult.BROADCAST_ENDED;
        }
        if (result == 4) {
            return ChatSendResult.RATE_LIMITED;
        }
        return ChatSendResult.SENT;
    }

    public long participantCount(long channelId) {
        return redis.opsForSet().size(participantsKey(channelId));
    }

    public static String participantsKey(long channelId) {
        return PARTICIPANTS_KEY_PREFIX + channelId;
    }

    // nicknameFromDb는 캐시가 비었을 때 채울 값. 빈 문자열이면 채우지 않고 2를 돌려준다
    private Long sendScript(long channelId, long memberId, String sessionId, String text, boolean streamer,
                            String nicknameFromDb) {
        return redis.execute(SEND_SCRIPT,
                List.of("spring:session:sessions:" + sessionId,
                        LIVE_CHANNEL_KEY_PREFIX + channelId, NICKNAME_KEY_PREFIX + memberId, RATE_KEY_PREFIX + memberId,
                        participantsKey(channelId)),
                "chat:" + channelId, text, String.valueOf(System.currentTimeMillis()), String.valueOf(streamer),
                UUID.randomUUID().toString(), String.valueOf(memberId), nicknameFromDb,
                String.valueOf(MemberService.NICKNAME_CACHE_TTL.toSeconds()));
    }

    private void publish(long channelId, String nickname, String text) {
        ChatMessage message = new ChatMessage("CHAT", nickname, text, null, System.currentTimeMillis());
        try {
            publish(channelId, message);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Could not encode chat message", e);
        }
    }

    public void publishDonation(long channelId, String nickname, long amount, String text) {
        DonationMessage message = new DonationMessage("DONATION", nickname, amount, text, null, System.currentTimeMillis());
        try {
            publish(channelId, message);
        } catch (JsonProcessingException | RuntimeException failure) {
            log.warn("could not publish donation notification for channel {} ({})", channelId,
                    failure.getClass().getSimpleName());
        }
    }

    private void publish(long channelId, Object message) throws JsonProcessingException {
        redis.convertAndSend("chat:" + channelId, objectMapper.writeValueAsString(message));
    }

    private record DonationMessage(String type, String nickname, long amount, String text, String badge, long sentAt) {
    }
}
