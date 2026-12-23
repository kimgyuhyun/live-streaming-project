package com.livestream.chat;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.livestream.follow.FollowMapper;
import com.livestream.member.Member;
import com.livestream.member.MemberMapper;
import com.livestream.member.MemberService;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;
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
    // 첫 값이 결과 이름이다. 닉네임이나 활동 제한을 모르면 아무것도 보내지 않고 UNKNOWN과 모르는 것의 이름을,
    // 막힌 회원이면 RESTRICTED와 풀리는 때(밀리초 또는 PERMANENT)를 돌려준다
    @SuppressWarnings("rawtypes")
    private static final DefaultRedisScript<List> SEND_SCRIPT = new DefaultRedisScript<>(
            ChatControlCopies.READ_COPY_LUA + """
            if redis.call('exists', KEYS[1]) == 0 then return {'LOGIN_REQUIRED'} end
            if redis.call('exists', KEYS[2]) == 0 then return {'BROADCAST_ENDED'} end
            local unknown = {'UNKNOWN'}
            local nickname = redis.call('get', KEYS[3])
            if not nickname and ARGV[7] ~= '' then
                -- DB에서 읽은 닉네임은 캐시가 비었을 때만 쓴다. 그사이 변경이 쓴 새 닉네임을 덮지 않는다
                nickname = ARGV[7]
                redis.call('SET', KEYS[3], nickname, 'EX', ARGV[8])
            end
            if not nickname then table.insert(unknown, 'NICKNAME') end
            -- 채널 주인은 활동 제한을 받지 않는다
            local restriction = 'NONE'
            if ARGV[4] ~= 'true' then
                local access = read_copy(KEYS[6], KEYS[7], ARGV[9], ARGV[10], 'restriction')
                if access then restriction = access.restriction else table.insert(unknown, 'ACCESS') end
            end
            if #unknown > 1 then return unknown end
            local rateKey = KEYS[4]
            local time = redis.call('TIME')
            local now = tonumber(time[1]) * 1000 + math.floor(tonumber(time[2]) / 1000)
            if restriction == 'PERMANENT' then return {'RESTRICTED', restriction} end
            if restriction ~= 'NONE' and now < restriction then
                return {'RESTRICTED', string.format('%.0f', restriction)}
            end
            redis.call('ZREMRANGEBYSCORE', rateKey, '-inf', '(' .. (now - 5000))
            if redis.call('ZCARD', rateKey) >= 5 then return {'RATE_LIMITED'} end
            local badge = cjson.null
            if ARGV[4] == 'true' then badge = 'STREAMER' end
            local message = cjson.encode({type='CHAT', memberId=tonumber(ARGV[6]), nickname=nickname, text=ARGV[2],
                badge=badge, sentAt=tonumber(ARGV[3])})
            redis.call('ZADD', rateKey, now, ARGV[5])
            redis.call('EXPIRE', rateKey, 10)
            redis.call('SADD', KEYS[5], ARGV[6])
            redis.call('publish', ARGV[1], message)
            return {'SENT'}
            """, List.class);
    // 부르는 사이 다른 값의 만료가 와도 닉네임과 활동 제한을 한 번씩 읽으면 끝난다
    private static final int MAX_SCRIPT_CALLS = 3;

    private final MemberMapper memberMapper;
    private final StringRedisTemplate redis;
    private final ObjectMapper objectMapper;
    private final FindByIndexNameSessionRepository<? extends Session> sessionRepository;
    private final ChatRestrictionMapper restrictionMapper;
    private final ChatSettingsService settingsService;
    private final FollowMapper followMapper;

    public ChatService(MemberMapper memberMapper, StringRedisTemplate redis, ObjectMapper objectMapper,
                       FindByIndexNameSessionRepository<? extends Session> sessionRepository,
                       ChatRestrictionMapper restrictionMapper, ChatSettingsService settingsService,
                       FollowMapper followMapper) {
        this.memberMapper = memberMapper;
        this.redis = redis;
        this.objectMapper = objectMapper;
        this.sessionRepository = sessionRepository;
        this.restrictionMapper = restrictionMapper;
        this.settingsService = settingsService;
        this.followMapper = followMapper;
    }

    void send(long channelId, Long memberId, String text) {
        String nickname = redis.opsForValue().get(NICKNAME_KEY_PREFIX + memberId);
        if (nickname == null) {
            Member member = memberMapper.findById(Objects.requireNonNull(memberId)).orElseThrow();
            nickname = member.getNickname();
            redis.opsForValue().setIfAbsent(NICKNAME_KEY_PREFIX + memberId, nickname, MemberService.NICKNAME_CACHE_TTL);
        }
        publish(channelId, memberId, nickname, text);
    }

    public ChatSendResult send(long channelId, long memberId, String sessionId, String text, boolean streamer) {
        try {
            if (sessionRepository.findById(sessionId) == null) {
                return ChatSendResult.LOGIN_REQUIRED;
            }
            return checkAndPublish(channelId, memberId, sessionId, text, streamer);
        } catch (DataAccessException failure) {
            log.warn("could not check chat for channel {} ({})", channelId, failure.getClass().getSimpleName());
            return ChatSendResult.CHECK_FAILED;
        }
    }

    private ChatSendResult checkAndPublish(long channelId, long memberId, String sessionId, String text,
                                           boolean streamer) {
        String readId = UUID.randomUUID().toString();
        String nicknameFromDb = "";
        String accessFromDb = "";
        for (int call = 0; call < MAX_SCRIPT_CALLS; call++) {
            List<String> result = sendScript(channelId, memberId, sessionId, text, streamer, nicknameFromDb, readId,
                    accessFromDb);
            if (!result.getFirst().equals("UNKNOWN")) {
                return toSendResult(memberId, result);
            }
            if (result.contains("NICKNAME")) {
                nicknameFromDb = memberMapper.findById(memberId).orElseThrow().getNickname();
            }
            if (result.contains("ACCESS")) {
                accessFromDb = readAccess(channelId, memberId);
            }
        }
        return ChatSendResult.CHECK_FAILED;
    }

    private static ChatSendResult toSendResult(long memberId, List<String> result) {
        return switch (ChatSendResult.Code.valueOf(result.getFirst())) {
            case SENT -> ChatSendResult.SENT;
            case LOGIN_REQUIRED -> ChatSendResult.LOGIN_REQUIRED;
            case BROADCAST_ENDED -> ChatSendResult.BROADCAST_ENDED;
            case RATE_LIMITED -> ChatSendResult.RATE_LIMITED;
            case CHECK_FAILED -> ChatSendResult.CHECK_FAILED;
            case RESTRICTED -> ChatSendResult.restricted(new ActiveRestriction(memberId, endOf(result.get(1))));
        };
    }

    private static OffsetDateTime endOf(String restriction) {
        return restriction.equals("PERMANENT") ? null
                : Instant.ofEpochMilli(Long.parseLong(restriction)).atOffset(ZoneOffset.UTC);
    }

    // chat:access 사본의 내용. 영구와 제한 없음을 서로 다른 값으로 적는다(PRD chat C4)
    private String readAccess(long channelId, long memberId) {
        String restriction = restrictionMapper.findActive(channelId, memberId)
                .map(active -> active.expiresAt() == null ? "\"PERMANENT\""
                        : String.valueOf(active.expiresAt().toInstant().toEpochMilli()))
                .orElse("\"NONE\"");
        return "{\"restriction\":" + restriction + "}";
    }

    public long participantCount(long channelId) {
        return redis.opsForSet().size(participantsKey(channelId));
    }

    public static String participantsKey(long channelId) {
        return PARTICIPANTS_KEY_PREFIX + channelId;
    }

    // nicknameFromDb와 accessFromDb는 사본이 비었을 때 채울 값. 아직 읽지 않았으면 빈 문자열이다
    @SuppressWarnings("unchecked")
    private List<String> sendScript(long channelId, long memberId, String sessionId, String text, boolean streamer,
                                    String nicknameFromDb, String readId, String accessFromDb) {
        ChatControlCopies.Copy access = ChatControlCopies.Copy.access(channelId, memberId);
        return redis.execute(SEND_SCRIPT,
                List.of("spring:session:sessions:" + sessionId,
                        LIVE_CHANNEL_KEY_PREFIX + channelId, NICKNAME_KEY_PREFIX + memberId, RATE_KEY_PREFIX + memberId,
                        participantsKey(channelId), access.key(), access.changingKey()),
                "chat:" + channelId, text, String.valueOf(System.currentTimeMillis()), String.valueOf(streamer),
                UUID.randomUUID().toString(), String.valueOf(memberId), nicknameFromDb,
                String.valueOf(MemberService.NICKNAME_CACHE_TTL.toSeconds()), readId, accessFromDb);
    }

    private void publish(long channelId, long memberId, String nickname, String text) {
        ChatMessage message = new ChatMessage("CHAT", memberId, nickname, text, null, System.currentTimeMillis());
        try {
            publish(channelId, message);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Could not encode chat message", e);
        }
    }

    public void publishDonation(long channelId, long memberId, String nickname, long amount, String text) {
        DonationMessage message = new DonationMessage("DONATION", memberId, nickname, amount, text, null,
                System.currentTimeMillis());
        try {
            publish(channelId, message);
        } catch (JsonProcessingException | RuntimeException failure) {
            log.warn("could not publish donation notification for channel {} ({})", channelId,
                    failure.getClass().getSimpleName());
        }
    }

    // 화면이 들고 있는 그 회원의 채팅과 후원을 지우게 한다. 실패해도 막기는 이미 저장됐다(PRD chat C5)
    public void publishHide(long channelId, long memberId) {
        try {
            publish(channelId, new HideMessage("HIDE", memberId));
        } catch (JsonProcessingException | RuntimeException failure) {
            log.warn("could not publish hide for channel {} ({})", channelId, failure.getClass().getSimpleName());
        }
    }

    private void publish(long channelId, Object message) throws JsonProcessingException {
        redis.convertAndSend("chat:" + channelId, objectMapper.writeValueAsString(message));
    }

    private record DonationMessage(String type, long memberId, String nickname, long amount, String text, String badge,
                                   long sentAt) {
    }

    private record HideMessage(String type, long memberId) {
    }
}
