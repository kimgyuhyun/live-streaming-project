package com.livestream.chat;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.livestream.follow.FollowMapper;
import com.livestream.member.Member;
import com.livestream.member.MemberMapper;
import com.livestream.member.MemberService;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayDeque;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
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
    private static final String LOG_KEY_PREFIX = "chat:log:";
    private static final int MAX_RECENT_MESSAGES = 50;
    private static final int MAX_RECENT_BYTES = 64 * 1024;
    private static final String RECENT_PREFIX = "{\"type\":\"RECENT\",\"messages\":[";
    private static final String RECENT_SUFFIX = "]}";

    // 최근 기록은 유실을 허용한다. 남기지 못해도 실시간 전달을 이어간다.
    private static final String PUBLISH_LUA = """
            local function publish(topic, broadcast, message)
                if broadcast and string.match(broadcast, '^%d+$') then
                    local fields = {'type', message.type, 'memberId', tostring(message.memberId)}
                    if message.type ~= 'HIDE' then
                        table.insert(fields, 'nickname')
                        table.insert(fields, message.nickname)
                        table.insert(fields, 'text')
                        table.insert(fields, message.text)
                        table.insert(fields, 'badge')
                        table.insert(fields, message.badge == cjson.null and '' or message.badge)
                    end
                    if message.type == 'DONATION' then
                        table.insert(fields, 'amount')
                        table.insert(fields, tostring(message.amount))
                    end
                    local id = redis.pcall('XADD', 'chat:log:' .. broadcast, 'MAXLEN', 100, '*', unpack(fields))
                    if type(id) == 'string' then
                        message.id = id
                        if message.type ~= 'HIDE' then
                            message.sentAt = tonumber(string.match(id, '^%d+'))
                        end
                    end
                end
                redis.call('publish', topic, cjson.encode(message))
            end
            """;

    private static final DefaultRedisScript<Long> PUBLISH_EVENT = new DefaultRedisScript<>(PUBLISH_LUA + """
            local broadcast = redis.call('GET', KEYS[1])
            if ARGV[2] ~= '' and broadcast ~= ARGV[2] then broadcast = false end
            publish(ARGV[1], broadcast, cjson.decode(ARGV[3]))
            return 1
            """, Long.class);

    @SuppressWarnings("rawtypes")
    private static final DefaultRedisScript<List> RECENT = new DefaultRedisScript<>("""
            local broadcast = redis.call('GET', KEYS[1])
            if not broadcast then return {} end
            return redis.call('XREVRANGE', ARGV[1] .. broadcast, '+', '-', 'COUNT', 100)
            """, List.class);

    // 첫 값은 결과 이름이다. UNKNOWN에는 필요한 DB 항목, RESTRICTED에는 풀리는 때, SLOW_MODE에는 남은 초가 붙는다.
    @SuppressWarnings("rawtypes")
    private static final DefaultRedisScript<List> SEND_SCRIPT = new DefaultRedisScript<>(
            ChatControlCopies.READ_COPY_LUA + PUBLISH_LUA + """
            if redis.call('exists', KEYS[1]) == 0 then return {'LOGIN_REQUIRED'} end
            local broadcast = redis.call('GET', KEYS[2])
            if not broadcast then return {'BROADCAST_ENDED'} end
            local unknown = {'UNKNOWN'}
            local nickname = redis.call('get', KEYS[3])
            if not nickname and ARGV[7] ~= '' then
                -- DB에서 읽은 닉네임은 캐시가 비었을 때만 쓴다. 그사이 변경이 쓴 새 닉네임을 덮지 않는다
                nickname = ARGV[7]
                redis.call('SET', KEYS[3], nickname, 'EX', ARGV[8])
            end
            if not nickname then table.insert(unknown, 'NICKNAME') end
            -- 이전 형식의 사본에 빠진 항목도 같은 읽기 번호로 다시 채운다.
            local restriction = 'NONE'
            local access, rules
            if ARGV[4] ~= 'true' then
                access = read_copy(KEYS[6], KEYS[7], ARGV[9], ARGV[10], 'restriction')
                if access and access.following == nil then
                    access = read_copy(KEYS[6], KEYS[7], ARGV[9], ARGV[10], 'following')
                end
                if access then restriction = access.restriction else table.insert(unknown, 'ACCESS') end
                rules = read_copy(KEYS[8], KEYS[9], ARGV[9], ARGV[11], 'audience')
                if rules and rules.slowModeEnabled == nil then
                    rules = read_copy(KEYS[8], KEYS[9], ARGV[9], ARGV[11], 'slowModeEnabled')
                end
                if rules and rules.slowModeSeconds == nil then
                    rules = read_copy(KEYS[8], KEYS[9], ARGV[9], ARGV[11], 'slowModeSeconds')
                end
                if rules and rules.bannedWords == nil then
                    rules = read_copy(KEYS[8], KEYS[9], ARGV[9], ARGV[11], 'bannedWords')
                end
                if not rules then table.insert(unknown, 'RULES') end
            end
            if #unknown > 1 then return unknown end
            local rateKey = KEYS[4]
            local time = redis.call('TIME')
            local now = tonumber(time[1]) * 1000 + math.floor(tonumber(time[2]) / 1000)
            if restriction == 'PERMANENT' then return {'RESTRICTED', restriction} end
            if restriction ~= 'NONE' and now < restriction then
                return {'RESTRICTED', string.format('%.0f', restriction)}
            end
            if rules and rules.audience == 'FOLLOWERS' and not access.following then
                return {'FOLLOWERS_ONLY'}
            end
            if rules then
                for _, word in ipairs(rules.bannedWords) do
                    -- 마지막 인자 true: 단어를 패턴이 아니라 적힌 글자 그대로 찾는다
                    if string.find(ARGV[12], word, 1, true) then return {'BANNED_WORD'} end
                end
            end
            redis.call('ZREMRANGEBYSCORE', rateKey, '-inf', '(' .. (now - 5000))
            if redis.call('ZCARD', rateKey) >= 5 then return {'RATE_LIMITED'} end
            if rules and rules.slowModeEnabled then
                local last = tonumber(redis.call('GET', KEYS[10]))
                if last then
                    local remaining = last + rules.slowModeSeconds * 1000 - now
                    if remaining > 0 then return {'SLOW_MODE', tostring(math.ceil(remaining / 1000))} end
                end
                redis.call('SET', KEYS[10], now, 'EX', 60)
            end
            local badge = cjson.null
            if ARGV[4] == 'true' then badge = 'STREAMER' end
            local message = {type='CHAT', memberId=tonumber(ARGV[6]), nickname=nickname, text=ARGV[2],
                badge=badge, sentAt=tonumber(ARGV[3])}
            redis.call('ZADD', rateKey, now, ARGV[5])
            redis.call('EXPIRE', rateKey, 10)
            redis.call('SADD', KEYS[5], ARGV[6])
            publish(ARGV[1], broadcast, message)
            return {'SENT'}
            """, List.class);
    // 세 번째에도 모르는 값이 있으면 보내지 않는다(PRD chat C4).
    private static final int MAX_SCRIPT_CALLS = 3;

    private final MemberMapper memberMapper;
    private final StringRedisTemplate redis;
    private final ObjectMapper objectMapper;
    private final FindByIndexNameSessionRepository<? extends Session> sessionRepository;
    private final ChatRestrictionMapper restrictionMapper;
    private final ChatSettingsService settingsService;
    private final FollowMapper followMapper;
    private final ChatBannedWordService bannedWordService;

    public ChatService(MemberMapper memberMapper, StringRedisTemplate redis, ObjectMapper objectMapper,
                       FindByIndexNameSessionRepository<? extends Session> sessionRepository,
                       ChatRestrictionMapper restrictionMapper, ChatSettingsService settingsService,
                       FollowMapper followMapper, ChatBannedWordService bannedWordService) {
        this.memberMapper = memberMapper;
        this.redis = redis;
        this.objectMapper = objectMapper;
        this.sessionRepository = sessionRepository;
        this.restrictionMapper = restrictionMapper;
        this.settingsService = settingsService;
        this.followMapper = followMapper;
        this.bannedWordService = bannedWordService;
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
        String rulesFromDb = "";
        for (int call = 0; call < MAX_SCRIPT_CALLS; call++) {
            List<String> result = sendScript(channelId, memberId, sessionId, text, streamer, nicknameFromDb, readId,
                    accessFromDb, rulesFromDb);
            if (!result.getFirst().equals("UNKNOWN")) {
                return toSendResult(memberId, result);
            }
            if (call == MAX_SCRIPT_CALLS - 1) break;
            if (result.contains("NICKNAME")) {
                nicknameFromDb = memberMapper.findById(memberId).orElseThrow().getNickname();
            }
            if (result.contains("ACCESS")) {
                accessFromDb = readAccess(channelId, memberId);
            }
            if (result.contains("RULES")) {
                rulesFromDb = readRules(channelId);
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
            case FOLLOWERS_ONLY -> ChatSendResult.FOLLOWERS_ONLY;
            case BANNED_WORD -> ChatSendResult.BANNED_WORD;
            case SLOW_MODE -> ChatSendResult.slowMode(Integer.parseInt(result.get(1)));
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
        return "{\"restriction\":" + restriction + ",\"following\":" + followMapper.exists(memberId, channelId) + "}";
    }

    private String readRules(long channelId) {
        ChatSettings settings = settingsService.forChannel(channelId);
        ChatRules rules = new ChatRules(settings.audience(), settings.slowModeEnabled(), settings.slowModeSeconds(),
                bannedWordService.normalizedWords(channelId));
        try {
            return objectMapper.writeValueAsString(rules);
        } catch (JsonProcessingException failure) {
            throw new org.springframework.dao.DataRetrievalFailureException("Could not encode chat rules", failure);
        }
    }

    public long participantCount(long channelId) {
        return redis.opsForSet().size(participantsKey(channelId));
    }

    public static String participantsKey(long channelId) {
        return PARTICIPANTS_KEY_PREFIX + channelId;
    }

    // DB에서 아직 읽지 않은 값은 빈 문자열이다.
    @SuppressWarnings("unchecked")
    private List<String> sendScript(long channelId, long memberId, String sessionId, String text, boolean streamer,
                                    String nicknameFromDb, String readId, String accessFromDb, String rulesFromDb) {
        ChatControlCopies.Copy access = ChatControlCopies.Copy.access(channelId, memberId);
        ChatControlCopies.Copy rules = ChatSettingsService.rules(channelId);
        return redis.execute(SEND_SCRIPT,
                List.of("spring:session:sessions:" + sessionId,
                        LIVE_CHANNEL_KEY_PREFIX + channelId, NICKNAME_KEY_PREFIX + memberId, RATE_KEY_PREFIX + memberId,
                        participantsKey(channelId), access.key(), access.changingKey(), rules.key(), rules.changingKey(),
                        "chat:slow:" + channelId + ":" + memberId),
                "chat:" + channelId, text, String.valueOf(System.currentTimeMillis()), String.valueOf(streamer),
                UUID.randomUUID().toString(), String.valueOf(memberId), nicknameFromDb,
                String.valueOf(MemberService.NICKNAME_CACHE_TTL.toSeconds()), readId, accessFromDb, rulesFromDb,
                ChatBannedWordService.comparable(text));
    }

    private void publish(long channelId, long memberId, String nickname, String text) {
        ChatMessage message = new ChatMessage("CHAT", memberId, nickname, text, null, System.currentTimeMillis());
        try {
            publish(channelId, message);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Could not encode chat message", e);
        }
    }

    Optional<String> recent(long channelId) {
        try {
            List<?> rows = redis.execute(RECENT, List.of(LIVE_CHANNEL_KEY_PREFIX + channelId), LOG_KEY_PREFIX);
            return recentFrame(rows);
        } catch (JsonProcessingException | RuntimeException failure) {
            // 이 조회를 기다리던 연결은 최근 채팅 없이 실시간 전달을 이어간다.
            log.warn("could not read recent chat for channel {} ({})", channelId, failure.getClass().getSimpleName());
            return Optional.empty();
        }
    }

    private Optional<String> recentFrame(List<?> rows) throws JsonProcessingException {
        var hidden = new HashSet<Long>();
        var messages = new ArrayDeque<String>();
        int bytes = RECENT_PREFIX.length() + RECENT_SUFFIX.length();
        // 최신 글부터 거꾸로 읽으면 HIDE 이후에 쓴 글은 이미 골라 둔 상태다.
        for (Object row : rows) {
            List<?> entry = (List<?>) row;
            String id = (String) entry.getFirst();
            List<?> fields = (List<?>) entry.getLast();
            ObjectNode message = objectMapper.createObjectNode();
            for (int i = 0; i < fields.size(); i += 2) {
                message.put((String) fields.get(i), (String) fields.get(i + 1));
            }
            long memberId = Long.parseLong(message.path("memberId").asText());
            if ("HIDE".equals(message.path("type").asText())) {
                hidden.add(memberId);
                continue;
            }
            if (hidden.contains(memberId)) continue;
            message.put("memberId", memberId);
            message.put("id", id);
            message.put("sentAt", Long.parseLong(id.substring(0, id.indexOf('-'))));
            if (message.path("badge").asText().isEmpty()) message.putNull("badge");
            if (message.has("amount")) message.put("amount", Long.parseLong(message.path("amount").asText()));

            String json = objectMapper.writeValueAsString(message);
            bytes += json.getBytes(StandardCharsets.UTF_8).length + (messages.isEmpty() ? 0 : 1);
            if (bytes > MAX_RECENT_BYTES) break;
            messages.addFirst(json);
            if (messages.size() == MAX_RECENT_MESSAGES) break;
        }
        if (messages.isEmpty()) return Optional.empty();
        return Optional.of(RECENT_PREFIX + String.join(",", messages) + RECENT_SUFFIX);
    }

    public void publishDonation(long channelId, long broadcastId, long memberId, String nickname, long amount,
                                String text) {
        DonationMessage message = new DonationMessage("DONATION", memberId, nickname, amount, text, null,
                System.currentTimeMillis());
        try {
            publishEvent(channelId, Long.toString(broadcastId), message);
        } catch (JsonProcessingException | RuntimeException failure) {
            log.warn("could not publish donation notification for channel {} ({})", channelId,
                    failure.getClass().getSimpleName());
        }
    }

    // 화면이 들고 있는 그 회원의 채팅과 후원을 지우게 한다. 실패해도 막기는 이미 저장됐다(PRD chat C5)
    public void publishHide(long channelId, long memberId) {
        try {
            publishEvent(channelId, "", new HideMessage("HIDE", memberId));
        } catch (JsonProcessingException | RuntimeException failure) {
            log.warn("could not publish hide for channel {} ({})", channelId, failure.getClass().getSimpleName());
        }
    }

    private void publishEvent(long channelId, String expectedBroadcast, Object message) throws JsonProcessingException {
        redis.execute(PUBLISH_EVENT, List.of(LIVE_CHANNEL_KEY_PREFIX + channelId),
                "chat:" + channelId, expectedBroadcast, objectMapper.writeValueAsString(message));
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
