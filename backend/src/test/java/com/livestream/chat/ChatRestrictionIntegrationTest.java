package com.livestream.chat;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.catchThrowableOfType;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.livestream.LiveStreamingApplication;
import com.livestream.TestcontainersConfiguration;
import com.livestream.UniqueSuffix;
import com.livestream.broadcast.BroadcastService;
import com.livestream.channel.ChannelMapper;
import com.livestream.channel.StudioTerms;
import com.livestream.channel.StudioTermsService;
import com.livestream.common.error.BusinessException;
import com.livestream.common.error.ErrorCode;
import com.livestream.follow.FollowService;
import com.livestream.follow.FollowMapper;
import com.livestream.member.LoginMember;
import com.livestream.member.MemberMapper;
import com.livestream.member.Role;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.Callable;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.IntPredicate;
import java.util.function.Supplier;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.mybatis.spring.SqlSessionTemplate;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.context.annotation.Import;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.data.redis.RedisConnectionFailureException;
import org.springframework.data.redis.core.RedisCallback;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.data.redis.listener.RedisMessageListenerContainer;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.session.FindByIndexNameSessionRepository;
import org.springframework.session.Session;
import org.springframework.session.SessionRepository;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.json.JsonCompareMode;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.oracle.OracleContainer;

// 활동 제한(#169)이 채팅·후원·목록에 걸리는 흐름과, Redis 사본이 DB와 어긋나지 않는 순서(PRD chat C4)
@SpringBootTest
@AutoConfigureMockMvc
@Import(TestcontainersConfiguration.class)
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class ChatRestrictionIntegrationTest {

    private static final String PATH = "/api/studio/chat-restrictions";
    private static final String ORIGIN = "http://localhost:8000";
    private static final String PERMANENT_TEXT = "이 채널에서 활동이 제한되었습니다";
    // 끝을 2099-12-24 09:40 UTC로 맞췄을 때의 문구
    private static final String FIXED_END = "2099-12-24 09:40:00";
    private static final String FIXED_END_TEXT = "12월 24일 18:40까지 이 채널에서 활동이 제한되었습니다";

    @MockitoSpyBean
    private StringRedisTemplate redis;

    @Autowired private ChatWebSocketHandler firstHandler;
    @Autowired private ChatService firstChatService;
    @Autowired private ChatRestrictionService restrictions;
    @Autowired private ChatRestrictionMapper restrictionMapper;
    @Autowired private ChatControlCopies copies;
    @Autowired private ChannelMapper channelMapper;
    @Autowired private MemberMapper memberMapper;
    @Autowired private BroadcastService broadcastService;
    @Autowired private StudioTermsService studioTermsService;
    @Autowired private TransactionTemplate transactionTemplate;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private MockMvc mvc;
    @Autowired private ObjectMapper json;
    @Autowired private FindByIndexNameSessionRepository<? extends Session> sessionRepository;
    @Autowired private OracleContainer oracle;
    @Autowired @Qualifier("redisContainer") private GenericContainer<?> redisContainer;
    @Autowired @Qualifier("chatRedisMessageListenerContainer") private RedisMessageListenerContainer listenerContainer;

    private ConfigurableApplicationContext secondContext;
    private ChatWebSocketHandler secondHandler;
    private ChatService secondChatService;
    private final List<Connection> connections = new ArrayList<>();

    private Streamer streamer;
    private long channelId;
    private Viewer viewer;
    private String login;

    @BeforeAll
    void startSecondServer() {
        secondContext = new SpringApplicationBuilder(LiveStreamingApplication.class)
                .run("--server.port=0",
                        "--spring.datasource.url=" + oracle.getJdbcUrl(),
                        "--spring.datasource.username=" + oracle.getUsername(),
                        "--spring.datasource.password=" + oracle.getPassword(),
                        "--spring.data.redis.host=" + redisContainer.getHost(),
                        "--spring.data.redis.port=" + redisContainer.getMappedPort(6379),
                        "--app.scheduling.enabled=false",
                        "--app.operator.email=",
                        "--app.operator.password=");
        secondHandler = secondContext.getBean(ChatWebSocketHandler.class);
        secondChatService = secondContext.getBean(ChatService.class);
    }

    @AfterAll
    void stopSecondServer() {
        if (secondContext != null) {
            secondContext.close();
        }
    }

    @BeforeEach
    void setUp() {
        streamer = newStreamer();
        channelId = streamer.channelId();
        viewer = newViewer();
        login = newLogin();
        goLive(channelId);
    }

    @AfterEach
    void closeConnections() {
        connections.forEach(connection ->
                connection.handler().afterConnectionClosed(connection.session(), CloseStatus.NORMAL));
        connections.clear();
    }

    private record Streamer(long id, String nickname, long channelId) {
    }

    private record Viewer(long id, String nickname) {
    }

    private record Connection(ChatWebSocketHandler handler, WebSocketSession session, BlockingQueue<String> received) {
    }

    private Viewer newMember(String prefix, Role role) {
        String nickname = prefix + UniqueSuffix.next();
        String email = UUID.randomUUID() + "@example.test";
        jdbc.update("INSERT INTO member (email, password_hash, nickname, role) VALUES (?, 'x', ?, ?)",
                email, nickname, role.name());
        return new Viewer(jdbc.queryForObject("SELECT id FROM member WHERE email = ?", Long.class, email), nickname);
    }

    private Viewer newViewer() {
        return newMember("시청자", Role.MEMBER);
    }

    private Streamer newStreamer() {
        Viewer member = newMember("방송인", Role.STREAMER);
        studioTermsService.agree(member.id(), EnumSet.allOf(StudioTerms.class));
        jdbc.update("INSERT INTO channel (member_id, name) VALUES (?, ?)", member.id(), member.nickname());
        long id = jdbc.queryForObject("SELECT id FROM channel WHERE member_id = ?", Long.class, member.id());
        return new Streamer(member.id(), member.nickname(), id);
    }

    private void goLive(long channel) {
        broadcastService.onAvailable("live/" + channel);
        redis.opsForValue().setIfAbsent("chat:live:" + channel, Long.toString(channel));
    }

    @SuppressWarnings("unchecked")
    private String newLogin() {
        SessionRepository<Session> repository = (SessionRepository<Session>) sessionRepository;
        Session session = repository.createSession();
        repository.save(session);
        return session.getId();
    }

    private Connection connect(ChatWebSocketHandler handler, long channel, Long memberId) throws Exception {
        WebSocketSession session = mock(WebSocketSession.class);
        when(session.getId()).thenReturn(UUID.randomUUID().toString());
        when(session.getAttributes()).thenReturn(memberId == null
                ? Map.of("channelId", channel)
                : Map.of("channelId", channel, "memberId", memberId, "sessionId", login));
        when(session.isOpen()).thenReturn(true);
        BlockingQueue<String> received = new LinkedBlockingQueue<>();
        doAnswer(invocation -> {
            received.add(invocation.<TextMessage>getArgument(0).getPayload());
            return null;
        }).when(session).sendMessage(any());
        handler.afterConnectionEstablished(session);
        Connection connection = new Connection(handler, session, received);
        connections.add(connection);
        return connection;
    }

    private void type(Connection connection, String text) throws Exception {
        connection.handler().handleTextMessage(connection.session(),
                new TextMessage(json.writeValueAsString(Map.of("text", text))));
    }

    private JsonNode take(Connection connection) throws Exception {
        String payload = connection.received().poll(5, TimeUnit.SECONDS);
        assertThat(payload).as("WebSocket message").isNotNull();
        return json.readTree(payload);
    }

    private static void assertSilent(Connection connection) throws Exception {
        assertThat(connection.received().poll(300, TimeUnit.MILLISECONDS)).isNull();
    }

    private ObjectNode error(String code, String message) {
        return json.valueToTree(Map.of("type", "ERROR", "code", code, "message", message));
    }

    private JsonNode hide(long memberId) throws Exception {
        String broadcast = redis.opsForValue().get("chat:live:" + channelId);
        var latest = redis.opsForStream().reverseRange("chat:log:" + broadcast,
                org.springframework.data.domain.Range.unbounded(), org.springframework.data.redis.connection.Limit.limit().count(1));
        assertThat(latest).hasSize(1);
        String id = latest.getFirst().getId().getValue();
        return json.readTree("{\"type\":\"HIDE\",\"memberId\":" + memberId + ",\"id\":\"" + id + "\"}");
    }

    // 결과 코드 이름(SENT·RESTRICTED·CHECK_FAILED·BROADCAST_ENDED)
    private String chat(ChatService service) {
        return String.valueOf(service.send(channelId, viewer.id(), login, "안녕", false));
    }

    private ChatRestrictionItem restrict(RestrictionDuration duration) {
        return restrictions.restrict(streamer.id(),
                new RestrictMemberRequest(null, viewer.id(), duration.name(), null));
    }

    private String accessKey() {
        return "chat:access:" + channelId + ":" + viewer.id();
    }

    private String changingKey() {
        return "chat:access:changing:" + channelId + ":" + viewer.id();
    }

    private int rows() {
        return jdbc.queryForObject("SELECT COUNT(*) FROM chat_restriction WHERE channel_id = ? AND member_id = ?",
                Integer.class, channelId, viewer.id());
    }

    // 끝나는 때를 바꾸고 사본을 지운다. end는 UTC 시각 식이다
    private void moveEnd(String endExpression) {
        assertThat(jdbc.update("UPDATE chat_restriction SET expires_at = " + endExpression
                + " WHERE channel_id = ? AND member_id = ?", channelId, viewer.id())).isEqualTo(1);
        redis.delete(accessKey());
    }

    private void restrictUntilFixedEnd() {
        restrict(RestrictionDuration.TEN_MINUTES);
        moveEnd("TIMESTAMP '" + FIXED_END + "'");
    }

    private static List<String> keysWith(String key) {
        return argThat(keys -> keys != null && keys.contains(key));
    }

    // 이 회원의 "변경 중" 표시·마무리 스크립트 중 고른 번째 호출만 실패시킨다(1번째가 표시, 2번째가 마무리).
    // 채팅 확인 스크립트도 같은 키를 읽으므로 방송 중 키가 있는 호출은 뺀다. inThread가 다른 스레드의 호출은 세지 않는다
    private void failChangeScript(IntPredicate failing, Supplier<Thread> inThread) {
        AtomicInteger calls = new AtomicInteger();
        doAnswer(invocation -> {
            List<String> keys = invocation.getArgument(1);
            boolean counted = !keys.contains("chat:live:" + channelId) && Thread.currentThread() == inThread.get();
            if (counted && failing.test(calls.incrementAndGet())) {
                throw new RedisConnectionFailureException("test change mark failure");
            }
            return invocation.callRealMethod();
        }).when(redis).execute(any(RedisScript.class), keysWith(changingKey()), any(Object[].class));
    }

    private static MockHttpServletRequestBuilder as(MockHttpServletRequestBuilder request, long memberId, Role role) {
        return request.header("Origin", ORIGIN).with(authentication(UsernamePasswordAuthenticationToken.authenticated(
                new LoginMember(memberId, role), null, List.of(new SimpleGrantedAuthority("ROLE_" + role.name())))));
    }

    private ResultActions postRestriction(String body) throws Exception {
        return mvc.perform(as(post(PATH).contentType(MediaType.APPLICATION_JSON).content(body),
                streamer.id(), Role.STREAMER));
    }

    private void givePoints(long points) {
        jdbc.update("INSERT INTO point_account (member_id, type, balance) VALUES (?, 'HOLD', ?)", viewer.id(), points);
    }

    private ResultActions donate(String key) throws Exception {
        return donate(key, "{\"amount\":1000,\"message\":\"응원해요\"}");
    }

    private ResultActions donate(String key, String body) throws Exception {
        return mvc.perform(as(post("/api/channels/" + channelId + "/donations")
                .header("Idempotency-Key", key)
                .contentType(MediaType.APPLICATION_JSON)
                .content(body), viewer.id(), Role.MEMBER));
    }

    private static final String BANNED_WORDS = "/api/studio/chat-banned-words";

    @Autowired private ChatBannedWordService bannedWords;

    private String say(ChatService service, String text) {
        return String.valueOf(service.send(channelId, viewer.id(), login, text, false));
    }

    // "단어1"부터 count개를 DB에 바로 넣는다
    private void fillWords(int count) {
        for (int i = 1; i <= count; i++) {
            jdbc.update("INSERT INTO chat_banned_word (channel_id, word, normalized_word) VALUES (?, ?, ?)",
                    channelId, "단어" + i, "단어" + i);
        }
    }

    // 이 채널의 금칙어를 등록한 순서로
    private List<String> words() {
        return jdbc.queryForList("SELECT word FROM chat_banned_word WHERE channel_id = ? ORDER BY id",
                String.class, channelId);
    }

    @Autowired private ChatSettingsService settings;
    @Autowired private FollowService follows;
    @Autowired private FollowMapper followMapper;
    @MockitoSpyBean private SqlSessionTemplate sql;

    private static final String SETTINGS = "/api/studio/chat-settings";
    private static final String AUDIENCE = SETTINGS + "/audience";
    private static final String SLOW_MODE = SETTINGS + "/slow-mode";
    private static final String FOLLOWERS = "{\"audience\":\"FOLLOWERS\"}";
    private static final String TEN = "{\"slowModeEnabled\":true,\"slowModeSeconds\":10}";

    private String rulesKey() {
        return "chat:rules:" + channelId;
    }

    private String slowKey() {
        return "chat:slow:" + channelId + ":" + viewer.id();
    }

    private ResultActions putSettings(String path, String body) throws Exception {
        return mvc.perform(as(put(path).contentType(MediaType.APPLICATION_JSON).content(body),
                streamer.id(), Role.STREAMER));
    }

    private static void fullSettings(ResultActions response, String audience, boolean enabled, int seconds)
            throws Exception {
        response.andExpect(status().isOk()).andExpect(jsonPath("$.audience").value(audience))
                .andExpect(jsonPath("$.slowModeEnabled").value(enabled))
                .andExpect(jsonPath("$.slowModeSeconds").value(seconds));
    }

    private static <T> List<T> atOnce(List<Callable<T>> calls) throws Exception {
        CountDownLatch ready = new CountDownLatch(calls.size());
        CountDownLatch start = new CountDownLatch(1);
        try (ExecutorService executor = Executors.newFixedThreadPool(calls.size())) {
            List<Future<T>> futures = new ArrayList<>();
            for (Callable<T> call : calls) {
                futures.add(executor.submit(() -> {
                    ready.countDown();
                    if (!start.await(10, TimeUnit.SECONDS)) throw new IllegalStateException("start timeout");
                    return call.call();
                }));
            }
            assertThat(ready.await(10, TimeUnit.SECONDS)).isTrue();
            start.countDown();
            List<T> results = new ArrayList<>();
            for (Future<T> future : futures) results.add(future.get(30, TimeUnit.SECONDS));
            return results;
        }
    }

    @Nested
    @DisplayName("StudioChatSettingsController")
    class SettingsApi {

        @Test
        @DisplayName("should return ALL disabled and five seconds when the channel has no settings")
        void defaults() {
            assertThat(settings.get(streamer.id())).isEqualTo(new ChatSettings(Audience.ALL, false, 5));
        }

        @Test
        @DisplayName("should preserve independent settings across broadcasts when both fields are saved and the interval changes while off")
        void independentChanges() {
            settings.updateAudience(streamer.id(), Audience.FOLLOWERS);
            assertThat(settings.updateSlowMode(streamer.id(), false, 30))
                    .isEqualTo(new ChatSettings(Audience.FOLLOWERS, false, 30));
            settings.updateSlowMode(streamer.id(), true, 30);
            settings.updateAudience(streamer.id(), Audience.ALL);
            broadcastService.onUnavailable("live/" + channelId);
            goLive(channelId);
            assertThat(settings.get(streamer.id())).isEqualTo(new ChatSettings(Audience.ALL, true, 30));
        }

        @Test
        @DisplayName("should return full owner settings when GET and both PUTs use the signed in channel")
        void ownerOnly() throws Exception {
            Streamer other = newStreamer();
            fullSettings(mvc.perform(as(get(SETTINGS), streamer.id(), Role.STREAMER)), "ALL", false, 5);
            fullSettings(putSettings(AUDIENCE, FOLLOWERS), "FOLLOWERS", false, 5);
            fullSettings(putSettings(SLOW_MODE, TEN), "FOLLOWERS", true, 10);
            fullSettings(mvc.perform(as(get(SETTINGS).param("channelId", String.valueOf(channelId)),
                    other.id(), Role.STREAMER)), "ALL", false, 5);
            fullSettings(mvc.perform(as(get(SETTINGS), streamer.id(), Role.STREAMER)), "FOLLOWERS", true, 10);
        }

        @Test
        @DisplayName("should accept exactly three five ten thirty and sixty when checking each interval and its neighbors")
        void allowedIntervals() throws Exception {
            for (int seconds : List.of(3, 5, 10, 30, 60)) {
                fullSettings(putSettings(SLOW_MODE, TEN.replace("10", Integer.toString(seconds))),
                        "ALL", true, seconds);
            }
            for (int seconds : List.of(2, 4, 6, 9, 11, 29, 31, 59, 61)) {
                invalid(SLOW_MODE, TEN.replace("10", Integer.toString(seconds)));
            }
        }

        @Test
        @DisplayName("should keep both values when first audience and slow mode saves overlap")
        void concurrentFirstSave() throws Exception {
            ChatSettingsService other = secondContext.getBean(ChatSettingsService.class);
            List<ChatSettings> saved = atOnce(List.of(
                    () -> settings.updateAudience(streamer.id(), Audience.FOLLOWERS),
                    () -> other.updateSlowMode(streamer.id(), true, 60)));
            assertThat(saved).hasSize(2);
            assertThat(settings.get(streamer.id())).isEqualTo(new ChatSettings(Audience.FOLLOWERS, true, 60));
            assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM chat_setting WHERE channel_id = ?",
                    Integer.class, channelId)).isOne();
        }

        private void invalid(String path, String body) throws Exception {
            putSettings(path, body).andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("INVALID_INPUT"));
        }

        @Test
        @DisplayName("should return INVALID_INPUT when audience or slow mode fields are missing null or invalid")
        void badInputs() throws Exception {
            for (String value : List.of("null", "\"\"", "\"MANAGERS\"", "1")) {
                invalid(AUDIENCE, "{\"audience\":" + value + "}");
            }
            invalid(AUDIENCE, "{}");
            for (String body : List.of("{}", "{\"slowModeEnabled\":false}", "{\"slowModeSeconds\":3}",
                    TEN.replace("true", "null"), TEN.replace("10", "null"), TEN.replace("10", "10.5"),
                    TEN.replace("true", "\"false\""), TEN.replace("10", "\"10\""))) {
                invalid(SLOW_MODE, body);
            }
        }

        @Test
        @DisplayName("should forbid all three settings endpoints when the member is neither a streamer nor an operator")
        void studioRoleRequired() throws Exception {
            fullSettings(mvc.perform(as(get(SETTINGS), streamer.id(), Role.STREAMER)), "ALL", false, 5);
            for (var request : settingsRequests()) {
                mvc.perform(as(request, viewer.id(), Role.MEMBER))
                        .andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("FORBIDDEN"));
            }
        }

        @Test
        @DisplayName("should let an operator read and change the settings of only their own channel")
        void operatorOwnChannel() throws Exception {
            Viewer operator = newMember("운영자", Role.OPERATOR);
            studioTermsService.agree(operator.id(), EnumSet.allOf(StudioTerms.class));
            jdbc.update("INSERT INTO channel (member_id, name) VALUES (?, ?)", operator.id(), operator.nickname());

            var requests = settingsRequests();
            fullSettings(mvc.perform(as(requests.get(0), operator.id(), Role.OPERATOR)), "ALL", false, 5);
            fullSettings(mvc.perform(as(requests.get(1), operator.id(), Role.OPERATOR)), "FOLLOWERS", false, 5);
            fullSettings(mvc.perform(as(requests.get(2), operator.id(), Role.OPERATOR)), "FOLLOWERS", true, 10);

            assertThat(settings.get(streamer.id())).isEqualTo(new ChatSettings(Audience.ALL, false, 5));
        }

        @Test
        @DisplayName("should reject all three settings endpoints when an operator has not agreed to the studio terms")
        void operatorTermsRequired() throws Exception {
            Viewer operator = newMember("운영자", Role.OPERATOR);
            jdbc.update("INSERT INTO channel (member_id, name) VALUES (?, ?)", operator.id(), operator.nickname());

            for (var request : settingsRequests()) {
                mvc.perform(as(request, operator.id(), Role.OPERATOR))
                        .andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("STUDIO_TERMS_NOT_AGREED"));
            }
        }

        private List<MockHttpServletRequestBuilder> settingsRequests() {
            return List.of(get(SETTINGS),
                    put(AUDIENCE).contentType(MediaType.APPLICATION_JSON).content(FOLLOWERS),
                    put(SLOW_MODE).contentType(MediaType.APPLICATION_JSON).content(TEN));
        }

        @Test
        @DisplayName("should return 503 and preserve both fields when marking either settings change fails")
        void markFailure() throws Exception {
            settings.updateSlowMode(streamer.id(), false, 30);
            doThrow(new RedisConnectionFailureException("mark failed")).when(redis)
                    .execute(any(RedisScript.class), keysWith("chat:rules:changing:" + channelId), any(Object[].class));
            for (ResultActions result : List.of(putSettings(AUDIENCE, FOLLOWERS), putSettings(SLOW_MODE, TEN))) {
                result.andExpect(status().isServiceUnavailable())
                        .andExpect(jsonPath("$.code").value("CHAT_CONTROL_UNAVAILABLE"));
            }
            assertThat(settings.get(streamer.id())).isEqualTo(new ChatSettings(Audience.ALL, false, 30));
        }

        @Test
        @DisplayName("should return 503 and preserve membership and follower count when marking follow or unfollow fails")
        void followMarkFailure() throws Exception {
            String path = "/api/channels/" + channelId + "/follow";
            failChangeScript(call -> true, Thread::currentThread);
            mvc.perform(as(put(path), viewer.id(), Role.MEMBER)).andExpect(status().isServiceUnavailable())
                    .andExpect(jsonPath("$.code").value("CHAT_CONTROL_UNAVAILABLE"));
            assertThat(follows.isFollowing(viewer.id(), channelId)).isFalse();
            assertThat(channelMapper.findById(channelId).orElseThrow().getFollowerCount()).isZero();
            secondContext.getBean(FollowService.class).follow(viewer.id(), channelId);
            mvc.perform(as(delete(path), viewer.id(), Role.MEMBER)).andExpect(status().isServiceUnavailable())
                    .andExpect(jsonPath("$.code").value("CHAT_CONTROL_UNAVAILABLE"));
            assertThat(follows.isFollowing(viewer.id(), channelId)).isTrue();
            assertThat(channelMapper.findById(channelId).orElseThrow().getFollowerCount()).isOne();
        }
    }

    @Nested
    @DisplayName("ChatService.send settings")
    class SettingsSend {

        private void followersOnly() {
            settings.updateAudience(streamer.id(), Audience.FOLLOWERS);
        }

        private void enable(int seconds) {
            settings.updateSlowMode(streamer.id(), true, seconds);
        }

        @Test
        @DisplayName("should allow reading and donations when a nonfollower cannot write in a followers only channel")
        void canReadAndDonate() throws Exception {
            followersOnly();
            Connection reader = connect(secondHandler, channelId, viewer.id());
            assertThat(chat(firstChatService)).isEqualTo("FOLLOWERS_ONLY");
            assertThat(firstChatService.send(channelId, streamer.id(), login, "환영", true))
                    .isEqualTo(ChatSendResult.SENT);
            assertThat(take(reader).path("text").asText()).isEqualTo("환영");
            givePoints(2000);
            donate(UUID.randomUUID().toString()).andExpect(status().isCreated());
            assertThat(take(reader).path("type").asText()).isEqualTo("DONATION");
        }

        @Test
        @DisplayName("should deliver immediately after follow and reject immediately after unfollow when access was cached")
        void immediatelyAfterChange() throws Exception {
            followersOnly();
            Connection reader = connect(secondHandler, channelId, null);
            assertThat(chat(firstChatService)).isEqualTo("FOLLOWERS_ONLY");
            follows.follow(viewer.id(), channelId);
            assertThat(chat(secondChatService)).isEqualTo("SENT");
            assertThat(take(reader).path("text").asText()).isEqualTo("안녕");
            follows.unfollow(viewer.id(), channelId);
            assertThat(chat(firstChatService)).isEqualTo("FOLLOWERS_ONLY");
            assertSilent(reader);
        }

        @Test
        @DisplayName("should apply audience and interval changes on both servers when copies are warm and after eviction")
        void bothServers() {
            assertThat(chat(firstChatService)).isEqualTo("SENT");
            followersOnly();
            for (ChatService server : List.of(firstChatService, secondChatService)) {
                assertThat(chat(server)).isEqualTo("FOLLOWERS_ONLY");
                redis.delete(List.of(rulesKey(), accessKey()));
                assertThat(chat(server)).isEqualTo("FOLLOWERS_ONLY");
            }
            settings.updateAudience(streamer.id(), Audience.ALL);
            enable(60);
            assertThat(chat(secondChatService)).isEqualTo("SENT");
            enable(30);
            for (ChatService server : List.of(firstChatService, secondChatService)) {
                assertThat(chat(server)).isEqualTo("SLOW_MODE");
                redis.delete(List.of(rulesKey(), accessKey()));
                assertThat(chat(server)).isEqualTo("SLOW_MODE");
            }
            settings.updateSlowMode(streamer.id(), false, 30);
            assertThat(chat(firstChatService)).isEqualTo("SENT");
            assertThat(chat(secondChatService)).isEqualTo("SENT");
        }

        @Test
        @DisplayName("should use one send script and no database reads when all copies are warm")
        void warmCopies() {
            followersOnly();
            follows.follow(viewer.id(), channelId);
            assertThat(chat(firstChatService)).isEqualTo("SENT");
            assertThat(redis.getExpire(rulesKey())).isBetween(1L, 600L);
            assertThat(redis.getExpire(accessKey())).isBetween(1L, 600L);
            clearInvocations(sql, redis);
            assertThat(chat(firstChatService)).isEqualTo("SENT");
            verify(redis).execute(any(RedisScript.class), keysWith("chat:live:" + channelId), any(Object[].class));
            verifyNoInteractions(sql);
        }

        @Test
        @DisplayName("should isolate slow mode when another member sends or the same member changes channels")
        void separateMemberAndChannel() {
            enable(10);
            assertThat(chat(firstChatService)).isEqualTo("SENT");
            assertThat(chat(secondChatService)).isEqualTo("SLOW_MODE");
            Streamer other = newStreamer();
            goLive(other.channelId());
            settings.updateSlowMode(other.id(), true, 10);
            assertThat(secondChatService.send(other.channelId(), viewer.id(), login, "다른 채널", false))
                    .isEqualTo(ChatSendResult.SENT);
            assertThat(firstChatService.send(channelId, newViewer().id(), newLogin(), "다른 회원", false))
                    .isEqualTo(ChatSendResult.SENT);
        }

        // 스크립트에서 Redis 시각만 고정해 1ms 경계를 네트워크 지연과 무관하게 확인한다.
        private AtomicInteger fixedClock() {
            AtomicInteger elapsed = new AtomicInteger();
            doAnswer(invocation -> {
                RedisScript<?> script = invocation.getArgument(0);
                long millis = 1800000000000L + elapsed.get();
                String fixed = script.getScriptAsString().replace("redis.call('TIME')",
                        "{" + millis / 1000 + "," + millis % 1000 * 1000 + "}");
                Object[] arguments = (Object[]) invocation.getRawArguments()[2];
                return secondContext.getBean(StringRedisTemplate.class).execute(
                        new DefaultRedisScript<>(fixed, List.class), invocation.getArgument(1), arguments);
            }).when(redis).execute(any(RedisScript.class), keysWith("chat:live:" + channelId), any(Object[].class));
            return elapsed;
        }

        @Test
        @DisplayName("should allow the next send when sixty seconds becomes three or off after five seconds")
        void shorterOrOff() {
            AtomicInteger elapsed = fixedClock();
            enable(60);
            assertThat(chat(firstChatService)).isEqualTo("SENT");
            elapsed.set(5000);
            enable(3);
            assertThat(chat(firstChatService)).isEqualTo("SENT");
            enable(60);
            elapsed.set(10000);
            settings.updateSlowMode(streamer.id(), false, 60);
            assertThat(chat(firstChatService)).isEqualTo("SENT");
            enable(60);
            elapsed.set(15000);
            assertThat(chat(firstChatService)).isEqualTo("SLOW_MODE");
            redis.delete(slowKey());
            assertThat(chat(firstChatService)).isEqualTo("SENT");
            enable(3);
            elapsed.set(17999);
            assertThat(chat(firstChatService)).isEqualTo("SLOW_MODE");
            elapsed.set(18000);
            assertThat(chat(firstChatService)).isEqualTo("SENT");
        }

        @Test
        @DisplayName("should deliver without resetting the last chat time when donating during slow mode")
        void donationDoesNotRestart() throws Exception {
            enable(60);
            assertThat(chat(firstChatService)).isEqualTo("SENT");
            String last = redis.opsForValue().get(slowKey());
            assertThat(last).isNotNull();
            Connection reader = connect(secondHandler, channelId, null);
            givePoints(2000);
            donate(UUID.randomUUID().toString()).andExpect(status().isCreated());
            assertThat(take(reader).path("type").asText()).isEqualTo("DONATION");
            assertThat(redis.opsForValue().get(slowKey())).isEqualTo(last);
            assertThat(chat(secondChatService)).isEqualTo("SLOW_MODE");
        }

        @Test
        @DisplayName("should deliver just one message when one member sends five concurrently across two servers in ten second slow mode")
        void deliversOnlyOneOfFiveConcurrentMessagesAcrossTwoServers() throws Exception {
            redis.opsForValue().set(rulesKey(),
                    "{\"audience\":\"ALL\",\"slowModeEnabled\":true,\"slowModeSeconds\":10,\"bannedWords\":[]}",
                    Duration.ofMinutes(10));
            Connection reader = connect(secondHandler, channelId, null);
            Callable<String> first = () -> chat(firstChatService);
            Callable<String> second = () -> chat(secondChatService);
            List<String> results = atOnce(List.of(first, second, first, second, first));
            assertThat(take(reader).path("type").asText()).isEqualTo("CHAT");
            assertThat(results).containsExactlyInAnyOrder("SENT", "SLOW_MODE", "SLOW_MODE", "SLOW_MODE", "SLOW_MODE");
            assertSilent(reader);
            assertThat(redis.opsForZSet().zCard("chat:rate:" + viewer.id())).isOne();
            assertThat(redis.getExpire(slowKey())).isBetween(1L, 60L);
        }

        // 두 번째 보내기 스크립트가 DB 값을 싣고 Redis에 도착하기 직전에 다른 서버의 변경을 커밋한다.
        private void changeBeforeRefill(Runnable change, String key, String expected) throws Exception {
            AtomicInteger calls = new AtomicInteger();
            doAnswer(invocation -> {
                if (calls.incrementAndGet() == 2) {
                    assertThat(redis.opsForValue().get(key)).contains("reading");
                    try (ExecutorService worker = Executors.newSingleThreadExecutor()) {
                        worker.submit(change).get(10, TimeUnit.SECONDS);
                    }
                }
                return invocation.callRealMethod();
            }).when(redis).execute(any(RedisScript.class), keysWith("chat:live:" + channelId), any(Object[].class));
            assertThat(chat(firstChatService)).isIn("SENT", "FOLLOWERS_ONLY");
            assertThat(calls.get()).isGreaterThanOrEqualTo(2);
            assertThat(redis.hasKey(key)).isFalse();
            assertThat(chat(secondChatService)).isEqualTo(expected);
        }

        @Test
        @DisplayName("should avoid caching stale rules when settings change between database read and refill")
        void doesNotCacheStaleRulesAfterSettingsChange() throws Exception {
            ChatSettingsService other = secondContext.getBean(ChatSettingsService.class);
            changeBeforeRefill(() -> other.updateAudience(streamer.id(), Audience.FOLLOWERS), rulesKey(), "FOLLOWERS_ONLY");
            assertThat(redis.opsForValue().get(rulesKey())).contains("FOLLOWERS");
        }

        @Test
        @DisplayName("should avoid caching stale access when follow commits between database read and refill")
        void doesNotCacheStaleAccessAfterFollow() throws Exception {
            followersOnly();
            FollowService other = secondContext.getBean(FollowService.class);
            changeBeforeRefill(() -> other.follow(viewer.id(), channelId), accessKey(), "SENT");
            assertThat(json.readTree(redis.opsForValue().get(accessKey())).get("following").booleanValue()).isTrue();
        }

        @Test
        @DisplayName("should avoid caching stale access when unfollow commits between database read and refill")
        void doesNotCacheStaleAccessAfterUnfollow() throws Exception {
            followersOnly();
            follows.follow(viewer.id(), channelId);
            FollowService other = secondContext.getBean(FollowService.class);
            changeBeforeRefill(() -> other.unfollow(viewer.id(), channelId), accessKey(), "FOLLOWERS_ONLY");
            assertThat(json.readTree(redis.opsForValue().get(accessKey())).get("following").booleanValue()).isFalse();
        }

        @Test
        @DisplayName("should send only the sender a seven second error without extending either limit when retrying after three and a half seconds")
        void roundedSeconds() throws Exception {
            AtomicInteger elapsed = fixedClock();
            enable(10);
            Connection sender = connect(firstHandler, channelId, viewer.id());
            Connection reader = connect(secondHandler, channelId, null);
            type(sender, "처음");
            assertThat(take(reader).path("text").asText()).isEqualTo("처음");
            assertThat(take(sender).path("text").asText()).isEqualTo("처음");
            String last = redis.opsForValue().get(slowKey());
            assertThat(last).isNotNull();
            for (int millis : List.of(3500, 3600, 3700, 3800, 3900, 3999, 4000)) {
                elapsed.set(millis);
                type(sender, "거절");
                String message = millis == 4000 ? "6초 후에 보낼 수 있습니다" : "7초 후에 보낼 수 있습니다";
                assertThat(take(sender)).isEqualTo(error("SLOW_MODE", message).put("text", "거절"));
            }
            assertSilent(reader);
            assertThat(redis.opsForValue().get(slowKey())).isEqualTo(last);
            assertThat(redis.opsForZSet().zCard("chat:rate:" + viewer.id())).isOne();
            elapsed.set(10000);
            type(sender, "재전송");
            assertThat(take(reader).path("text").asText()).isEqualTo("재전송");
        }

        @Test
        @DisplayName("should deny at 9999 milliseconds and deliver at 10000 when the interval is ten seconds")
        void exactInterval() {
            AtomicInteger elapsed = fixedClock();
            enable(10);
            assertThat(chat(firstChatService)).isEqualTo("SENT");
            elapsed.set(9999);
            assertThat(chat(firstChatService)).isEqualTo("SLOW_MODE");
            elapsed.set(10000);
            assertThat(chat(firstChatService)).isEqualTo("SENT");
        }

        @Test
        @DisplayName("should allow five rapid owner messages and rate limit the sixth when followers only and slow mode are enabled")
        void ownerRate() {
            followersOnly();
            enable(60);
            for (int i = 0; i < 5; i++) {
                assertThat(firstChatService.send(channelId, streamer.id(), login, "방송인", true))
                        .isEqualTo(ChatSendResult.SENT);
            }
            assertThat(secondChatService.send(channelId, streamer.id(), login, "방송인", true))
                    .isEqualTo(ChatSendResult.RATE_LIMITED);
        }

        @Test
        @DisplayName("should reject the owner's sixth message at 5000 ms and allow it at 5001 ms when five messages were sent at time zero with followers only and slow mode enabled")
        void ownerRateWindow() {
            AtomicInteger elapsed = fixedClock();
            followersOnly();
            enable(60);
            for (int i = 0; i < 5; i++) {
                assertThat(firstChatService.send(channelId, streamer.id(), login, "방송인", true))
                        .isEqualTo(ChatSendResult.SENT);
            }
            elapsed.set(5000);
            assertThat(firstChatService.send(channelId, streamer.id(), login, "방송인", true))
                    .isEqualTo(ChatSendResult.RATE_LIMITED);
            elapsed.set(5001);
            assertThat(firstChatService.send(channelId, streamer.id(), login, "방송인", true))
                    .isEqualTo(ChatSendResult.SENT);
        }

        @Test
        @DisplayName("should reload from the database when an access or rules copy lacks a required field")
        void incompleteCopies() throws Exception {
            followersOnly();
            follows.follow(viewer.id(), channelId);
            redis.opsForValue().set(accessKey(), "{\"restriction\":\"NONE\"}");
            assertThat(chat(firstChatService)).isEqualTo("SENT");
            assertThat(json.readTree(redis.opsForValue().get(accessKey())).get("following").booleanValue()).isTrue();
            restrict(RestrictionDuration.PERMANENT);
            redis.opsForValue().set(accessKey(), "{\"following\":true}");
            assertThat(chat(firstChatService)).isEqualTo("RESTRICTED");
            assertThat(redis.opsForValue().get(accessKey())).contains("PERMANENT");
            for (String missing : List.of("audience", "slowModeEnabled", "slowModeSeconds", "bannedWords")) {
                var incomplete = json.createObjectNode().put("audience", "ALL")
                        .put("slowModeEnabled", true).put("slowModeSeconds", 60);
                incomplete.putArray("bannedWords");
                incomplete.remove(missing);
                redis.opsForValue().set(rulesKey(), incomplete.toString());
                assertThat(chat(firstChatService)).isEqualTo("RESTRICTED");
                assertThat(json.readTree(redis.opsForValue().get(rulesKey())))
                        .isEqualTo(json.readTree("{\"audience\":\"FOLLOWERS\",\"slowModeEnabled\":false,"
                                + "\"slowModeSeconds\":5,\"bannedWords\":[]}"));
            }
        }

        @Test
        @DisplayName("should send only the sender FOLLOWERS_ONLY and publish nothing when a nonfollower writes")
        void followerError() throws Exception {
            followersOnly();
            Connection sender = connect(firstHandler, channelId, viewer.id());
            Connection reader = connect(secondHandler, channelId, null);
            type(sender, "안녕");
            assertThat(take(sender)).isEqualTo(error("FOLLOWERS_ONLY", "팔로워만 채팅할 수 있습니다"));
            assertSilent(sender);
            assertSilent(reader);
        }

        @Test
        @DisplayName("should send only RESTRICTED when a restricted nonfollower writes in followers only mode")
        void restrictedFirst() throws Exception {
            followersOnly();
            restrict(RestrictionDuration.PERMANENT);
            Connection sender = connect(firstHandler, channelId, viewer.id());
            type(sender, "안녕");
            assertThat(take(sender)).isEqualTo(error("RESTRICTED", PERMANENT_TEXT));
            assertSilent(sender);
        }

        @Test
        @DisplayName("should return CHECK_FAILED without publishing when rules cannot be loaded or remain unknown after three calls")
        void unavailableRules() throws Exception {
            Connection reader = connect(secondHandler, channelId, null);
            assertThat(chat(firstChatService)).isEqualTo("SENT");
            assertThat(take(reader).path("text").asText()).isEqualTo("안녕");
            redis.delete(rulesKey());
            doThrow(new DataAccessResourceFailureException("settings unavailable"))
                    .when(sql).selectOne(anyString(), any());
            assertThat(chat(firstChatService)).isEqualTo("CHECK_FAILED");
            reset(sql);
            AtomicInteger calls = new AtomicInteger();
            doAnswer(invocation -> {
                calls.incrementAndGet();
                return List.of("UNKNOWN", "RULES");
            }).when(redis).execute(any(RedisScript.class), keysWith("chat:live:" + channelId), any(Object[].class));
            assertThat(chat(firstChatService)).isEqualTo("CHECK_FAILED");
            assertThat(calls.get()).isEqualTo(3);
            assertSilent(reader);
        }
    }

    @Nested
    @DisplayName("ChatService.send banned words")
    class BannedWordSend {

        private ChatBannedWordService secondServer() {
            return secondContext.getBean(ChatBannedWordService.class);
        }

        private JsonNode copiedWords() throws Exception {
            return json.readTree(redis.opsForValue().get(rulesKey())).path("bannedWords");
        }

        @Test
        @DisplayName("should apply a registration and a deletion to the next message on both servers when copies are warm and after eviction")
        void appliesToNextMessage() {
            assertThat(say(firstChatService, "나쁜말")).isEqualTo("SENT");
            assertThat(say(secondChatService, "나쁜말")).isEqualTo("SENT");

            long id = bannedWords.register(streamer.id(), "나쁜말").id();
            for (ChatService server : List.of(firstChatService, secondChatService)) {
                assertThat(say(server, "나쁜말")).isEqualTo("BANNED_WORD");
                redis.delete(rulesKey());
                assertThat(say(server, "나쁜말")).isEqualTo("BANNED_WORD");
            }

            secondServer().delete(streamer.id(), id);
            assertThat(say(firstChatService, "나쁜말")).isEqualTo("SENT");
            redis.delete(rulesKey());
            assertThat(say(secondChatService, "나쁜말")).isEqualTo("SENT");
        }

        @Test
        @DisplayName("should deliver the owner's message when it contains a banned word")
        void exemptsOwner() throws Exception {
            bannedWords.register(streamer.id(), "나쁜말");
            Connection reader = connect(secondHandler, channelId, null);

            assertThat(say(firstChatService, "나쁜말")).isEqualTo("BANNED_WORD");
            assertThat(firstChatService.send(channelId, streamer.id(), login, "나쁜말 금지", true))
                    .isEqualTo(ChatSendResult.SENT);

            assertThat(take(reader).path("text").asText()).isEqualTo("나쁜말 금지");
        }

        @Test
        @DisplayName("should deliver the word in another channel when only one channel bans it")
        void appliesToOneChannel() {
            bannedWords.register(streamer.id(), "나쁜말");
            Streamer other = newStreamer();
            goLive(other.channelId());

            assertThat(say(firstChatService, "나쁜말")).isEqualTo("BANNED_WORD");
            assertThat(firstChatService.send(other.channelId(), viewer.id(), login, "나쁜말", false))
                    .isEqualTo(ChatSendResult.SENT);
        }

        @Test
        @DisplayName("should use one send script and no database reads when the copy holds 100 words and the message has 200 characters")
        void warmHundredWords() throws Exception {
            fillWords(99);
            bannedWords.register(streamer.id(), "끝말");
            assertThat(say(firstChatService, "안녕")).isEqualTo("SENT");
            assertThat(copiedWords()).hasSize(100);
            clearInvocations(sql, redis);

            assertThat(say(firstChatService, "가".repeat(200))).isEqualTo("SENT");

            verify(redis).execute(any(RedisScript.class), keysWith("chat:live:" + channelId), any(Object[].class));
            verifyNoInteractions(sql);
            assertThat(say(firstChatService, "가".repeat(198) + "끝말")).isEqualTo("BANNED_WORD");
        }

        @Test
        @DisplayName("should match symbols literally when the banned words contain a dot or a percent sign")
        void matchesLiterally() {
            bannedWords.register(streamer.id(), "a.b");
            bannedWords.register(streamer.id(), "100%");

            assertThat(say(firstChatService, "acb")).isEqualTo("SENT");
            assertThat(say(firstChatService, "100")).isEqualTo("SENT");
            assertThat(say(firstChatService, "xa.bx")).isEqualTo("BANNED_WORD");
            assertThat(say(firstChatService, "100% 확실")).isEqualTo("BANNED_WORD");
        }

        // 보내기가 DB의 옛 목록을 싣고 사본을 채우기 직전에 다른 서버의 변경을 커밋한다
        private void changeBeforeRefill(Runnable change, String judgedWithOldList, String next) throws Exception {
            AtomicInteger calls = new AtomicInteger();
            doAnswer(invocation -> {
                if (calls.incrementAndGet() == 2) {
                    assertThat(redis.opsForValue().get(rulesKey())).contains("reading");
                    try (ExecutorService worker = Executors.newSingleThreadExecutor()) {
                        worker.submit(change).get(10, TimeUnit.SECONDS);
                    }
                }
                return invocation.callRealMethod();
            }).when(redis).execute(any(RedisScript.class), keysWith("chat:live:" + channelId), any(Object[].class));

            assertThat(say(firstChatService, "나쁜말")).isEqualTo(judgedWithOldList);

            assertThat(calls.get()).isEqualTo(2);
            assertThat(redis.hasKey(rulesKey())).isFalse();
            assertThat(say(secondChatService, "나쁜말")).isEqualTo(next);
        }

        @Test
        @DisplayName("should avoid caching the old word list when a registration commits between database read and refill")
        void doesNotCacheListBeforeRegistration() throws Exception {
            changeBeforeRefill(() -> secondServer().register(streamer.id(), "나쁜말"), "SENT", "BANNED_WORD");
            assertThat(copiedWords()).isEqualTo(json.readTree("[\"나쁜말\"]"));
        }

        @Test
        @DisplayName("should avoid caching the old word list when a deletion commits between database read and refill")
        void doesNotCacheListBeforeDeletion() throws Exception {
            long id = bannedWords.register(streamer.id(), "나쁜말").id();
            changeBeforeRefill(() -> secondServer().delete(streamer.id(), id), "BANNED_WORD", "SENT");
            assertThat(copiedWords()).isEqualTo(json.readTree("[]"));
        }

        @Test
        @DisplayName("should reject a banned word when the rules copy was written without a word list")
        void reloadsCopyWithoutWords() throws Exception {
            bannedWords.register(streamer.id(), "나쁜말");
            redis.opsForValue().set(rulesKey(),
                    "{\"audience\":\"ALL\",\"slowModeEnabled\":false,\"slowModeSeconds\":5}", Duration.ofMinutes(10));

            assertThat(say(firstChatService, "나쁜말")).isEqualTo("BANNED_WORD");

            assertThat(copiedWords()).isEqualTo(json.readTree("[\"나쁜말\"]"));
        }

        @Test
        @DisplayName("should answer RESTRICTED then FOLLOWERS_ONLY then BANNED_WORD when several rules reject the same message")
        void reportsFirstRejection() {
            bannedWords.register(streamer.id(), "나쁜말");
            settings.updateAudience(streamer.id(), Audience.FOLLOWERS);
            restrict(RestrictionDuration.PERMANENT);

            assertThat(say(firstChatService, "나쁜말")).isEqualTo("RESTRICTED");
            restrictions.release(streamer.id(), viewer.id());
            assertThat(say(firstChatService, "나쁜말")).isEqualTo("FOLLOWERS_ONLY");
            follows.follow(viewer.id(), channelId);
            assertThat(say(firstChatService, "나쁜말")).isEqualTo("BANNED_WORD");
        }

        @Test
        @DisplayName("should leave the rate and slow mode records unchanged when a banned word is rejected")
        void leavesRecords() {
            bannedWords.register(streamer.id(), "나쁜말");
            settings.updateSlowMode(streamer.id(), true, 60);

            for (int i = 0; i < 6; i++) {
                assertThat(say(firstChatService, "나쁜말")).isEqualTo("BANNED_WORD");
            }

            assertThat(redis.hasKey("chat:rate:" + viewer.id())).isFalse();
            assertThat(redis.hasKey(slowKey())).isFalse();
            assertThat(say(firstChatService, "고운말")).isEqualTo("SENT");
        }

        @Test
        @DisplayName("should send only the sender BANNED_WORD without the word and publish nothing when spaces case or jamo differ")
        void rejectsVariants() throws Exception {
            bannedWords.register(streamer.id(), "Bad 말");
            Connection sender = connect(firstHandler, channelId, viewer.id());
            Connection reader = connect(secondHandler, channelId, null);

            // 뒤의 둘은 자모로 나뉜 "말"이다
            for (String text : List.of("이건 b a d말 이야", "BAD\u3000말", "bad\u1106\u1161\u11AF", "bad \u1106 \u1161 \u11AF")) {
                type(sender, text);
                assertThat(take(sender)).isEqualTo(error("BANNED_WORD", "사용할 수 없는 단어가 있습니다"));
            }

            assertSilent(sender);
            assertSilent(reader);
        }

        @Test
        @DisplayName("should return CHECK_FAILED and publish nothing when the banned words cannot be read")
        void rejectsWhenWordsAreUnreadable() throws Exception {
            bannedWords.register(streamer.id(), "나쁜말");
            Connection reader = connect(secondHandler, channelId, null);
            doThrow(new DataAccessResourceFailureException("banned words unavailable"))
                    .when(sql).selectList(anyString(), any());

            assertThat(say(firstChatService, "안녕")).isEqualTo("CHECK_FAILED");

            assertSilent(reader);
        }
    }

    @Nested
    @DisplayName("ChatBannedWordService")
    class BannedWords {

        private static final String TWENTY = "가나다라마바사아자차카타파하거너더러머버";

        // 등록되면 "OK", 거절되면 오류 코드 이름
        private String register(ChatBannedWordService server, String word) {
            try {
                server.register(streamer.id(), word);
                return "OK";
            } catch (BusinessException rejected) {
                return rejected.getCode().name();
            }
        }

        private String register(String word) {
            return register(bannedWords, word);
        }

        private List<String> registerAtOnce(String first, String second) throws Exception {
            ChatBannedWordService other = secondContext.getBean(ChatBannedWordService.class);
            return atOnce(List.of(() -> register(bannedWords, first), () -> register(other, second)));
        }

        @Test
        @DisplayName("should accept 1 and 20 visible characters and reject 0 and 21 with INVALID_INPUT when registering")
        void limitsLength() {
            assertThat(register("")).isEqualTo("INVALID_INPUT");
            assertThat(register(TWENTY + "서")).isEqualTo("INVALID_INPUT");
            assertThat(words()).isEmpty();

            assertThat(register("욕")).isEqualTo("OK");
            assertThat(register("\u3000" + TWENTY + "\u00A0 ")).isEqualTo("OK");
            assertThat(words()).containsExactly("욕", TWENTY);
        }

        @Test
        @DisplayName("should reject with INVALID_INPUT when the word has only ideographic or no-break spaces")
        void rejectsUnicodeBlanks() {
            assertThat(List.of("\u3000", "\u00A0", " \u3000\u00A0\t"))
                    .allSatisfy(word -> assertThat(register(word)).isEqualTo("INVALID_INPUT"));
            assertThat(words()).isEmpty();
        }

        @Test
        @DisplayName("should accept 200 code points and reject 201 with INVALID_INPUT when 20 visible characters carry combining marks")
        void limitsCodePoints() {
            // a와 결합 악센트 9개 = 코드 포인트 10개, 보이는 글자 1개
            String longest = ("a" + "\u0301".repeat(9)).repeat(20);

            assertThat(register(longest + "\u0301")).isEqualTo("INVALID_INPUT");
            assertThat(register(longest)).isEqualTo("OK");
            assertThat(words()).containsExactly(longest);
        }

        @Test
        @DisplayName("should answer BANNED_WORD_DUPLICATED when only spaces and case differ even at 100 words")
        void rejectsDuplicate() {
            assertThat(register("bad")).isEqualTo("OK");
            assertThat(register("B a D")).isEqualTo("BANNED_WORD_DUPLICATED");
            fillWords(99);
            assertThat(register("B a D")).isEqualTo("BANNED_WORD_DUPLICATED");
            assertThat(words()).hasSize(100);
        }

        @Test
        @DisplayName("should accept the 100th word and answer BANNED_WORD_LIMIT for the 101st when registering one by one")
        void limitsCount() {
            fillWords(99);
            assertThat(register("백 번째")).isEqualTo("OK");
            assertThat(register("백한 번째")).isEqualTo("BANNED_WORD_LIMIT");
            assertThat(words()).hasSize(100).contains("백 번째");
        }

        @Test
        @DisplayName("should register only one and keep 100 words when two servers add different words at once to 99")
        void limitsConcurrentRegistrations() throws Exception {
            fillWords(99);
            for (int round = 0; round < 5; round++) {
                List<String> results = registerAtOnce("하나", "둘");

                assertThat(results).containsExactlyInAnyOrder("OK", "BANNED_WORD_LIMIT");
                assertThat(words()).hasSize(100);
                jdbc.update("DELETE FROM chat_banned_word WHERE channel_id = ? AND word IN ('하나', '둘')", channelId);
            }
        }

        @Test
        @DisplayName("should register only one when two servers add the same word at once")
        void rejectsConcurrentDuplicate() throws Exception {
            for (int round = 0; round < 5; round++) {
                List<String> results = registerAtOnce("bad" + round, "B a D " + round);

                assertThat(results).containsExactlyInAnyOrder("OK", "BANNED_WORD_DUPLICATED");
                assertThat(words()).hasSize(round + 1);
            }
        }

        @Test
        @DisplayName("should keep the word when another streamer deletes it by id")
        void deletesOnlyOwnWord() {
            long id = bannedWords.register(streamer.id(), "나쁜말").id();

            bannedWords.delete(newStreamer().id(), id);
            assertThat(words()).containsExactly("나쁜말");

            bannedWords.delete(streamer.id(), id);
            assertThat(words()).isEmpty();
        }

        @Test
        @DisplayName("should answer 503 CHAT_CONTROL_UNAVAILABLE and leave the database unchanged when marking a registration or a deletion fails")
        void keepsDatabaseWhenMarkFails() throws Exception {
            long id = bannedWords.register(streamer.id(), "나쁜말").id();
            doThrow(new RedisConnectionFailureException("test change mark failure")).when(redis).execute(
                    any(RedisScript.class), keysWith("chat:rules:changing:" + channelId), any(Object[].class));

            for (MockHttpServletRequestBuilder request : List.of(
                    post(BANNED_WORDS).contentType(MediaType.APPLICATION_JSON).content("{\"word\":\"새말\"}"),
                    delete(BANNED_WORDS + "/" + id))) {
                mvc.perform(as(request, streamer.id(), Role.STREAMER))
                        .andExpect(status().isServiceUnavailable())
                        .andExpect(jsonPath("$.code").value("CHAT_CONTROL_UNAVAILABLE"));
            }

            assertThat(words()).containsExactly("나쁜말");
        }
    }

    @Nested
    @DisplayName("StudioChatBannedWordController")
    class BannedWordController {

        private ResultActions register(long memberId, String body) throws Exception {
            return mvc.perform(as(post(BANNED_WORDS).contentType(MediaType.APPLICATION_JSON).content(body),
                    memberId, Role.STREAMER));
        }

        @Test
        @DisplayName("should return the created word and list only the caller's words newest first when words are registered")
        void registersAndLists() throws Exception {
            register(streamer.id(), "{\"word\":\" Bad 말 \"}").andExpect(status().isCreated())
                    .andExpect(jsonPath("$.word").value("Bad 말"));
            register(streamer.id(), "{\"word\":\"둘째\"}").andExpect(status().isCreated());
            register(newStreamer().id(), "{\"word\":\"남의말\"}").andExpect(status().isCreated());

            mvc.perform(as(get(BANNED_WORDS), streamer.id(), Role.STREAMER)).andExpect(status().isOk())
                    .andExpect(content().json("[{\"id\":" + wordId("둘째") + ",\"word\":\"둘째\"},"
                            + "{\"id\":" + wordId("Bad 말") + ",\"word\":\"Bad 말\"}]", JsonCompareMode.STRICT));
        }

        private long wordId(String word) {
            return jdbc.queryForObject("SELECT id FROM chat_banned_word WHERE channel_id = ? AND word = ?",
                    Long.class, channelId, word);
        }

        @Test
        @DisplayName("should answer 400 INVALID_INPUT when the word is missing or null")
        void requiresWord() throws Exception {
            for (String body : List.of("{}", "{\"word\":null}")) {
                register(streamer.id(), body).andExpect(status().isBadRequest())
                        .andExpect(jsonPath("$.code").value("INVALID_INPUT"));
            }
            assertThat(words()).isEmpty();
        }

        @Test
        @DisplayName("should answer 403 on list register and delete when the member is not a streamer")
        void forbidsMembers() throws Exception {
            for (MockHttpServletRequestBuilder request : List.of(get(BANNED_WORDS),
                    post(BANNED_WORDS).contentType(MediaType.APPLICATION_JSON).content("{\"word\":\"나쁜말\"}"),
                    delete(BANNED_WORDS + "/1"))) {
                mvc.perform(as(request, viewer.id(), Role.MEMBER)).andExpect(status().isForbidden())
                        .andExpect(jsonPath("$.code").value("FORBIDDEN"));
            }
        }
    }

    @Nested
    @DisplayName("ChatService.send")
    class Send {

        @Test
        @DisplayName("should send RESTRICTED only to the sender and nothing to the room when the member is restricted for ten minutes")
        void rejectsOnlyToSender() throws Exception {
            restrictUntilFixedEnd();
            Connection sender = connect(firstHandler, channelId, viewer.id());
            Connection sameServer = connect(firstHandler, channelId, null);
            Connection otherServer = connect(secondHandler, channelId, null);

            type(sender, "막힌 채팅");

            assertThat(take(sender)).isEqualTo(error("RESTRICTED", FIXED_END_TEXT));
            assertSilent(sender);
            assertSilent(sameServer);
            assertSilent(otherServer);
        }

        // expires_at이 NULL인 행을 "제한 없음"으로 읽으면 첫 채팅이 통과한다
        @Test
        @DisplayName("should reject with the permanent wording from both the database and the copy when the member is restricted permanently")
        void rejectsPermanently() throws Exception {
            restrict(RestrictionDuration.PERMANENT);
            Connection sender = connect(firstHandler, channelId, viewer.id());
            assertThat(redis.hasKey(accessKey())).isFalse();

            type(sender, "DB로 판정");
            assertThat(take(sender)).isEqualTo(error("RESTRICTED", PERMANENT_TEXT));
            assertThat(redis.opsForValue().get(accessKey())).contains("PERMANENT");

            type(sender, "사본으로 판정");
            assertThat(take(sender)).isEqualTo(error("RESTRICTED", PERMANENT_TEXT));
        }

        @Test
        @DisplayName("should deliver the message in another channel when the member is restricted in only one channel")
        void deliversInOtherChannel() throws Exception {
            restrict(RestrictionDuration.PERMANENT);
            long other = newStreamer().channelId();
            goLive(other);
            Connection sender = connect(firstHandler, other, viewer.id());

            type(sender, "다른 채널");

            assertThat(take(sender).path("text").asText()).isEqualTo("다른 채널");
        }

        @Test
        @DisplayName("should reject on both servers when a restriction finishes after no restriction was copied to Redis")
        void rejectsAfterCopiedAsUnrestricted() {
            assertThat(chat(firstChatService)).isEqualTo("SENT");
            assertThat(redis.opsForValue().get(accessKey())).contains("NONE");

            restrict(RestrictionDuration.TEN_MINUTES);

            assertThat(List.of(chat(secondChatService), chat(firstChatService)))
                    .containsExactly("RESTRICTED", "RESTRICTED");
        }

        @Test
        @DisplayName("should reject after logging in again when Redis was emptied")
        void rejectsAfterRedisEmptied() {
            restrict(RestrictionDuration.TEN_MINUTES);
            redis.execute((RedisCallback<Void>) connection -> {
                connection.serverCommands().flushDb();
                return null;
            });
            login = newLogin();
            redis.opsForValue().set("chat:live:" + channelId, "1");

            assertThat(chat(firstChatService)).isEqualTo("RESTRICTED");
        }

        @Test
        @DisplayName("should carry the same member id on chats and donations when the nickname changed between them")
        void carriesMemberId() throws Exception {
            givePoints(1000);
            Connection sender = connect(firstHandler, channelId, viewer.id());
            type(sender, "이전 이름");
            JsonNode before = take(sender);
            String renamed = "영희" + UniqueSuffix.next();
            jdbc.update("UPDATE member SET nickname = ? WHERE id = ?", renamed, viewer.id());
            redis.delete("member:nickname:" + viewer.id());

            type(sender, "새 이름");
            JsonNode after = take(sender);
            donate(UUID.randomUUID().toString()).andExpect(status().isCreated());
            JsonNode donation = take(sender);

            assertThat(List.of(before.path("nickname").asText(), after.path("nickname").asText(),
                    donation.path("nickname").asText())).containsExactly(viewer.nickname(), renamed, renamed);
            assertThat(donation.path("type").asText()).isEqualTo("DONATION");
            assertThat(List.of(before.path("memberId").asLong(), after.path("memberId").asLong(),
                    donation.path("memberId").asLong())).containsOnly(viewer.id());
        }

        @Test
        @DisplayName("should reject before the end and deliver after it when the copy stays in Redis")
        void followsEndWithCopy() throws Exception {
            restrict(RestrictionDuration.TEN_MINUTES);
            moveEnd("SYS_EXTRACT_UTC(SYSTIMESTAMP) + INTERVAL '3' SECOND");
            assertThat(chat(firstChatService)).isEqualTo("RESTRICTED");
            String copy = redis.opsForValue().get(accessKey());
            assertThat(copy).contains("restriction");

            Thread.sleep(3_500);

            assertThat(chat(firstChatService)).isEqualTo("SENT");
            assertThat(redis.opsForValue().get(accessKey())).isEqualTo(copy);
        }

        @Test
        @DisplayName("should leave the rate record unchanged when a restricted message is rejected")
        void skipsRateRecord() {
            restrict(RestrictionDuration.TEN_MINUTES);

            assertThat(chat(firstChatService)).isEqualTo("RESTRICTED");

            assertThat(redis.opsForZSet().zCard("chat:rate:" + viewer.id())).isZero();
        }

        @Test
        @DisplayName("should answer BROADCAST_ENDED when a restricted member sends to an offline channel")
        void answersEndedFirst() {
            restrict(RestrictionDuration.TEN_MINUTES);
            redis.delete("chat:live:" + channelId);

            assertThat(chat(firstChatService)).isEqualTo("BROADCAST_ENDED");
        }

        @Test
        @DisplayName("should keep the copy for at most ten minutes when a chat fills it")
        void expiresCopy() {
            assertThat(chat(firstChatService)).isEqualTo("SENT");

            assertThat(redis.getExpire(accessKey())).isBetween(1L, 600L);
        }

        // DB에서 "제한 없음"을 읽은 뒤 채우기 전에 duringRead가 끝나는 순서를 매번 만든다
        private ChatService readingBefore(Runnable duringRead) {
            ChatRestrictionMapper readsBefore = mock(ChatRestrictionMapper.class);
            when(readsBefore.findActive(channelId, viewer.id())).thenAnswer(invocation -> {
                Optional<ActiveRestriction> before = restrictionMapper.findActive(channelId, viewer.id());
                assertThat(before).isEmpty();
                duringRead.run();
                return before;
            });
            return new ChatService(memberMapper, redis, json, sessionRepository, readsBefore, settings, followMapper,
                    bannedWords);
        }

        @Test
        @DisplayName("should reject the next message when a restriction finishes between the database read and the fill")
        void dropsStaleRead() {
            ChatService slowReader = readingBefore(() -> restrict(RestrictionDuration.TEN_MINUTES));

            chat(slowReader);

            assertThat(rows()).isEqualTo(1);
            assertThat(chat(firstChatService)).isEqualTo("RESTRICTED");
        }

        // 10초를 기다리지 않고, 읽기 번호의 만료가 10초 안인지 본 뒤 지워 만료를 만든다
        @Test
        @DisplayName("should reject the next message when the database read outlasts the ten second reading number during a restriction")
        void dropsReadOlderThanItsNumber() {
            ChatService slowReader = readingBefore(() -> {
                assertThat(redis.getExpire(accessKey())).isBetween(1L, 10L);
                redis.delete(accessKey());
                restrict(RestrictionDuration.TEN_MINUTES);
            });

            chat(slowReader);

            assertThat(rows()).isEqualTo(1);
            assertThat(chat(firstChatService)).isEqualTo("RESTRICTED");
        }

        // 막기가 열려 있을 때 읽고, 막기가 커밋과 마무리까지 끝난 뒤에 채우는 순서를 매번 만든다
        @Test
        @DisplayName("should reject the next message when the database is read during an open restriction and the fill comes after it finishes")
        void dropsReadMadeDuringOpenRestriction() throws Exception {
            CountDownLatch opened = new CountDownLatch(1);
            CountDownLatch finish = new CountDownLatch(1);
            CompletableFuture<Void> restricting = CompletableFuture.runAsync(() ->
                    copies.change(ChatControlCopies.Copy.access(channelId, viewer.id()), () -> {
                        restrictionMapper.merge(channelId, viewer.id(), RestrictionDuration.TEN_MINUTES, null);
                        opened.countDown();
                        Change.await(finish);
                        return null;
                    }));
            assertThat(opened.await(5, TimeUnit.SECONDS)).isTrue();
            AtomicBoolean finishedBeforeFill = new AtomicBoolean();
            ChatService slowReader = readingBefore(() -> {
                assertThat(restricting).isNotDone();
                assertThat(redis.opsForSet().size(changingKey())).isEqualTo(1);
                assertThat(redis.opsForValue().get(accessKey())).contains("reading");
                finish.countDown();
                assertThat(restricting).succeedsWithin(Duration.ofSeconds(10));
                assertThat(rows()).isEqualTo(1);
                assertThat(redis.hasKey(changingKey())).isFalse();
                finishedBeforeFill.set(true);
            });

            assertThat(chat(slowReader)).isEqualTo("SENT");

            assertThat(finishedBeforeFill).isTrue();
            assertThat(chat(firstChatService)).isEqualTo("RESTRICTED");
        }

        @Test
        @DisplayName("should send CHECK_FAILED, publish nothing and keep the connection open when Redis cannot be read")
        void reportsRedisFailure() throws Exception {
            Connection sender = connect(firstHandler, channelId, viewer.id());
            Connection observer = connect(secondHandler, channelId, null);
            doThrow(new RedisConnectionFailureException("test check failure")).when(redis)
                    .execute(any(RedisScript.class), keysWith("chat:live:" + channelId), any(Object[].class));

            type(sender, "확인 실패");

            assertThat(take(sender)).isEqualTo(error("CHECK_FAILED", "잠시 후 다시 시도해 주세요"));
            assertSilent(observer);
            assertStillConnected(sender);
        }

        @Test
        @DisplayName("should send CHECK_FAILED, publish nothing and keep the connection open when the database cannot be read")
        void reportsDatabaseFailure() throws Exception {
            AtomicBoolean failing = new AtomicBoolean(true);
            ChatRestrictionMapper unreadable = mock(ChatRestrictionMapper.class);
            when(unreadable.findActive(anyLong(), anyLong())).thenAnswer(invocation -> {
                if (failing.get()) {
                    throw new DataAccessResourceFailureException("test read failure");
                }
                return Optional.empty();
            });
            ChatWebSocketHandler handler = new ChatWebSocketHandler(
                    new ChatService(memberMapper, redis, json, sessionRepository, unreadable, settings, followMapper,
                            bannedWords),
                    listenerContainer, json);
            Connection sender = connect(handler, channelId, viewer.id());
            Connection observer = connect(secondHandler, channelId, null);

            type(sender, "확인 실패");

            assertThat(take(sender)).isEqualTo(error("CHECK_FAILED", "잠시 후 다시 시도해 주세요"));
            assertSilent(observer);
            failing.set(false);
            assertStillConnected(sender);
        }

        private void assertStillConnected(Connection sender) throws Exception {
            verify(sender.session(), never()).close(any());
            reset(redis);
            type(sender, "다시 보냄");
            assertThat(take(sender).path("text").asText()).isEqualTo("다시 보냄");
        }
    }

    @Nested
    @DisplayName("ChatControlCopies.change")
    class Change {

        private final ExecutorService executor = Executors.newSingleThreadExecutor();

        @AfterEach
        void stop() {
            executor.shutdownNow();
        }

        // 다른 스레드에서 변경을 열어 둔다. finish를 열면 write를 하고 커밋·마무리한다
        private record OpenChange(CountDownLatch finish, Future<?> done) {

            void complete() throws Exception {
                finish.countDown();
                done.get(10, TimeUnit.SECONDS);
            }
        }

        private OpenChange open(Runnable write) throws Exception {
            CountDownLatch opened = new CountDownLatch(1);
            CountDownLatch finish = new CountDownLatch(1);
            Future<?> done = executor.submit(() -> copies.change(ChatControlCopies.Copy.access(channelId, viewer.id()), () -> {
                opened.countDown();
                await(finish);
                write.run();
                return null;
            }));
            if (!opened.await(5, TimeUnit.SECONDS)) {
                done.get(1, TimeUnit.SECONDS); // 열지 못한 이유를 던진다
            }
            return new OpenChange(finish, done);
        }

        private static void await(CountDownLatch latch) {
            try {
                assertThat(latch.await(10, TimeUnit.SECONDS)).isTrue();
            } catch (InterruptedException e) {
                throw new IllegalStateException(e);
            }
        }

        private Thread executorThread() throws Exception {
            return executor.submit(Thread::currentThread).get(5, TimeUnit.SECONDS);
        }

        @Test
        @DisplayName("should let no read fill the copy when one of two overlapping changes is still open")
        void blocksFillWhileAnyChangeIsOpen() throws Exception {
            OpenChange restricting = open(() -> restrictionMapper.merge(channelId, viewer.id(),
                    RestrictionDuration.TEN_MINUTES, null));
            restrictions.release(streamer.id(), viewer.id());

            assertThat(chat(firstChatService)).isEqualTo("SENT");
            String copyWhileOpen = redis.opsForValue().get(accessKey());

            restricting.complete();
            assertThat(copyWhileOpen == null ? "" : copyWhileOpen).doesNotContain("restriction");
            assertThat(chat(firstChatService)).isEqualTo("RESTRICTED");
        }

        @Test
        @DisplayName("should judge as the database does when changes overlap and the restriction fails to finish its mark")
        void judgesByDatabaseWhenRestrictionMarkRemains() throws Exception {
            Thread restrictingThread = executorThread();
            failChangeScript(call -> call == 2, () -> restrictingThread);
            OpenChange restricting = open(() -> restrictionMapper.merge(channelId, viewer.id(),
                    RestrictionDuration.TEN_MINUTES, null));
            restrictions.release(streamer.id(), viewer.id());
            assertThat(chat(firstChatService)).isEqualTo("SENT");

            restricting.complete();

            assertThat(rows()).isEqualTo(1);
            assertThat(redis.opsForSet().size(changingKey())).isEqualTo(1);
            assertThat(List.of(chat(firstChatService), chat(secondChatService)))
                    .containsExactly("RESTRICTED", "RESTRICTED");
        }

        @Test
        @DisplayName("should judge as the database does when changes overlap and the release fails to finish its mark")
        void judgesByDatabaseWhenReleaseMarkRemains() throws Exception {
            Thread releasingThread = executorThread();
            failChangeScript(call -> call == 2, () -> releasingThread);
            OpenChange releasing = open(() -> restrictionMapper.delete(channelId, viewer.id()));
            restrict(RestrictionDuration.TEN_MINUTES);
            assertThat(chat(firstChatService)).isEqualTo("RESTRICTED");

            releasing.complete();

            assertThat(rows()).isZero();
            assertThat(redis.opsForSet().size(changingKey())).isEqualTo(1);
            assertThat(List.of(chat(firstChatService), chat(secondChatService))).containsExactly("SENT", "SENT");
        }

        @Test
        @DisplayName("should reject the next message when no restriction was copied and the only restriction fails to finish its mark")
        void rejectsWhenOnlyRestrictionMarkRemains() {
            assertThat(chat(firstChatService)).isEqualTo("SENT");
            assertThat(redis.opsForValue().get(accessKey())).contains("NONE");
            Thread restrictingThread = Thread.currentThread();
            failChangeScript(call -> call == 2, () -> restrictingThread);

            restrict(RestrictionDuration.TEN_MINUTES);

            assertThat(rows()).isEqualTo(1);
            assertThat(redis.opsForSet().size(changingKey())).isEqualTo(1);
            assertThat(List.of(chat(firstChatService), chat(secondChatService)))
                    .containsExactly("RESTRICTED", "RESTRICTED");
        }

        @Test
        @DisplayName("should clear its mark and keep the old judgement when the database change rolls back")
        void clearsMarkAfterRollback() {
            restrict(RestrictionDuration.TEN_MINUTES);
            IllegalStateException failure = new IllegalStateException("test rollback");

            assertThatThrownBy(() -> copies.change(ChatControlCopies.Copy.access(channelId, viewer.id()), () -> {
                assertThat(restrictionMapper.delete(channelId, viewer.id())).isEqualTo(1);
                throw failure;
            })).isSameAs(failure);

            assertThat(rows()).isEqualTo(1);
            assertThat(redis.hasKey(changingKey())).isFalse();
            assertThat(chat(firstChatService)).isEqualTo("RESTRICTED");
        }

        @Test
        @DisplayName("should refuse to run when a transaction is already open")
        void refusesOpenTransaction() {
            AtomicBoolean ran = new AtomicBoolean();
            ChatControlCopies.Copy copy = new ChatControlCopies.Copy(accessKey(), changingKey());

            assertThatThrownBy(() -> transactionTemplate.executeWithoutResult(transaction ->
                    copies.change(copy, () -> ran.getAndSet(true)))).isInstanceOf(IllegalStateException.class);

            assertThat(ran).isFalse();
            assertThat(redis.hasKey(changingKey())).isFalse();
        }
    }

    @Nested
    @DisplayName("ChatRestrictionService.restrict")
    class Restrict {

        private record Period(LocalDateTime from, LocalDateTime until) {
        }

        private Period period() {
            return jdbc.queryForObject("SELECT restricted_at, expires_at FROM chat_restriction"
                            + " WHERE channel_id = ? AND member_id = ?",
                    (row, index) -> new Period(row.getObject(1, LocalDateTime.class),
                            row.getObject(2, LocalDateTime.class)), channelId, viewer.id());
        }

        private Duration length() {
            Period period = period();
            return Duration.between(period.from(), period.until());
        }

        private String storedReason() {
            return jdbc.queryForObject("SELECT reason FROM chat_restriction WHERE channel_id = ? AND member_id = ?",
                    String.class, channelId, viewer.id());
        }

        private void restrictWithReason(String reason) {
            restrictions.restrict(streamer.id(),
                    new RestrictMemberRequest(null, viewer.id(), "TEN_MINUTES", reason));
        }

        @Test
        @DisplayName("should set the end exactly ten minutes, one day and seven days later and none for permanent when each duration is chosen")
        void setsEndByDuration() {
            List<Duration> lengths = new ArrayList<>();
            for (RestrictionDuration duration : List.of(RestrictionDuration.TEN_MINUTES, RestrictionDuration.ONE_DAY,
                    RestrictionDuration.SEVEN_DAYS)) {
                restrict(duration);
                lengths.add(length());
            }
            restrict(RestrictionDuration.PERMANENT);

            assertThat(lengths).containsExactly(Duration.ofMinutes(10), Duration.ofHours(24), Duration.ofHours(168));
            assertThat(period().until()).isNull();
        }

        @Test
        @DisplayName("should restart at seven days and keep one row when the member is restricted again before the end")
        void restartsPeriod() {
            restrict(RestrictionDuration.TEN_MINUTES);
            jdbc.update("UPDATE chat_restriction SET restricted_at = restricted_at - INTERVAL '5' MINUTE,"
                    + " expires_at = expires_at - INTERVAL '5' MINUTE WHERE channel_id = ? AND member_id = ?",
                    channelId, viewer.id());
            LocalDateTime firstStart = period().from();

            restrict(RestrictionDuration.SEVEN_DAYS);

            assertThat(rows()).isEqualTo(1);
            assertThat(length()).isEqualTo(Duration.ofHours(168));
            assertThat(period().from()).isAfterOrEqualTo(firstStart.plusMinutes(5));
            assertThat(restrictions.list(streamer.id(), 0, null).items())
                    .extracting(ChatRestrictionItem::memberId).containsExactly(viewer.id());
        }

        @Test
        @DisplayName("should apply only to the caller's channel when two streamers have channels")
        void appliesToOwnChannel() {
            Streamer other = newStreamer();

            restrictions.restrict(other.id(), new RestrictMemberRequest(null, viewer.id(), "PERMANENT", null));

            assertThat(jdbc.queryForList("SELECT channel_id FROM chat_restriction WHERE member_id = ?",
                    Long.class, viewer.id())).containsExactly(other.channelId());
            assertThat(chat(firstChatService)).isEqualTo("SENT");
        }

        @Test
        @DisplayName("should send one HIDE with the member id to both servers when restricting by member id")
        void hidesOnBothServers() throws Exception {
            Connection first = connect(firstHandler, channelId, null);
            Connection second = connect(secondHandler, channelId, null);

            restrict(RestrictionDuration.TEN_MINUTES);

            assertThat(take(first)).isEqualTo(hide(viewer.id()));
            assertThat(take(second)).isEqualTo(hide(viewer.id()));
            assertSilent(first);
            assertSilent(second);
        }

        @Test
        @DisplayName("should send HIDE when restricting by nickname")
        void hidesByNickname() throws Exception {
            Connection watching = connect(secondHandler, channelId, null);

            restrictions.restrict(streamer.id(),
                    new RestrictMemberRequest(viewer.nickname(), null, "ONE_DAY", null));

            assertThat(rows()).isEqualTo(1);
            assertThat(take(watching)).isEqualTo(hide(viewer.id()));
        }

        @Test
        @DisplayName("should send HIDE again when the member is already restricted")
        void hidesAgain() throws Exception {
            restrict(RestrictionDuration.PERMANENT);
            Connection watching = connect(firstHandler, channelId, null);

            restrict(RestrictionDuration.PERMANENT);

            assertThat(take(watching)).isEqualTo(hide(viewer.id()));
        }

        // 먼저 넣은 쪽이 커밋하기 전에 두 번째 요청이 같은 기본 키를 넣으려 하는 순서를 만든다
        @Test
        @DisplayName("should keep one row and fail neither request when the same member is first restricted twice at once")
        void survivesConcurrentFirstRestriction() throws Exception {
            CountDownLatch inserted = new CountDownLatch(1);
            try (ExecutorService executor = Executors.newSingleThreadExecutor()) {
                Future<?> first = executor.submit(() -> transactionTemplate.executeWithoutResult(transaction -> {
                    restrictionMapper.merge(channelId, viewer.id(), RestrictionDuration.TEN_MINUTES, "먼저");
                    inserted.countDown();
                    sleep(1_000);
                }));
                if (!inserted.await(5, TimeUnit.SECONDS)) {
                    first.get(1, TimeUnit.SECONDS); // 넣지 못한 이유를 던진다
                }

                restrictWithReason("나중");
                first.get(5, TimeUnit.SECONDS);
            }

            assertThat(rows()).isEqualTo(1);
            assertThat(storedReason()).isEqualTo("나중");
        }

        private static void sleep(long millis) {
            try {
                Thread.sleep(millis);
            } catch (InterruptedException e) {
                throw new IllegalStateException(e);
            }
        }

        @Test
        @DisplayName("should accept the reason when it has 100 visible characters")
        void acceptsLongestReason() {
            String reason = "가".repeat(99) + "👍";

            restrictWithReason(reason);

            assertThat(storedReason()).isEqualTo(reason);
        }

        @Test
        @DisplayName("should store no reason when the reason is blank")
        void storesNoBlankReason() {
            restrictWithReason("먼저 적은 사유");

            restrictWithReason("  \n ");

            assertThat(storedReason()).isNull();
        }

        @Test
        @DisplayName("should answer 503 CHAT_CONTROL_UNAVAILABLE and leave the database unchanged when the mark cannot be written")
        void leavesDatabaseWhenMarkFails() throws Exception {
            Thread caller = Thread.currentThread();
            failChangeScript(call -> true, () -> caller);

            postRestriction("{\"memberId\":" + viewer.id() + ",\"duration\":\"TEN_MINUTES\"}")
                    .andExpect(status().isServiceUnavailable())
                    .andExpect(jsonPath("$.code").value("CHAT_CONTROL_UNAVAILABLE"))
                    .andExpect(jsonPath("$.message").value("잠시 후 다시 시도해 주세요"));

            assertThat(rows()).isZero();
        }

        @Test
        @DisplayName("should succeed and reject the next chat when publishing HIDE fails")
        void succeedsWithoutHide() {
            doThrow(new RedisConnectionFailureException("test publish failure"))
                    .when(redis).execute(any(RedisScript.class), eq(List.of("chat:live:" + channelId)), any(Object[].class));

            ChatRestrictionItem item = restrict(RestrictionDuration.TEN_MINUTES);

            assertThat(item.memberId()).isEqualTo(viewer.id());
            verify(redis).execute(any(RedisScript.class), eq(List.of("chat:live:" + channelId)),
                    eq("chat:" + channelId), eq(""), anyString());
            assertThat(chat(firstChatService)).isEqualTo("RESTRICTED");
        }

        // 행을 넣은 뒤 같은 트랜잭션의 조회가 실패하는 경우
        @Test
        @DisplayName("should send no HIDE when the restriction rolls back")
        void sendsNoHideAfterRollback() throws Exception {
            Connection watching = connect(firstHandler, channelId, null);
            DataAccessResourceFailureException failure = new DataAccessResourceFailureException("test read back failure");
            ChatRestrictionMapper failsAfterMerge = mock(ChatRestrictionMapper.class);
            when(failsAfterMerge.merge(anyLong(), anyLong(), any(), any())).thenAnswer(invocation ->
                    restrictionMapper.merge(channelId, viewer.id(), RestrictionDuration.TEN_MINUTES, null));
            when(failsAfterMerge.findItem(anyLong(), anyLong())).thenThrow(failure);
            ChatRestrictionService failing = new ChatRestrictionService(failsAfterMerge, channelMapper, memberMapper,
                    copies, firstChatService);

            assertThatThrownBy(() -> failing.restrict(streamer.id(),
                    new RestrictMemberRequest(null, viewer.id(), "TEN_MINUTES", null))).isSameAs(failure);

            verify(failsAfterMerge).merge(anyLong(), anyLong(), any(), any());
            assertThat(rows()).isZero();
            assertSilent(watching);
        }
    }

    @Nested
    @DisplayName("ChatRestrictionService.release")
    class Release {

        @Test
        @DisplayName("should allow the next chat and donation and drop the list row when released early")
        void releasesEarly() throws Exception {
            givePoints(1000);
            restrict(RestrictionDuration.SEVEN_DAYS);
            assertThat(chat(firstChatService)).isEqualTo("RESTRICTED");

            restrictions.release(streamer.id(), viewer.id());

            assertThat(chat(firstChatService)).isEqualTo("SENT");
            donate(UUID.randomUUID().toString()).andExpect(status().isCreated());
            assertThat(restrictions.list(streamer.id(), 0, null).items()).isEmpty();
        }

        @Test
        @DisplayName("should succeed when the member is not restricted")
        void succeedsWhenNotRestricted() throws Exception {
            mvc.perform(as(delete(PATH + "/" + viewer.id()), streamer.id(), Role.STREAMER))
                    .andExpect(status().isNoContent());
        }

        @Test
        @DisplayName("should answer 503 CHAT_CONTROL_UNAVAILABLE and keep the restriction when the mark cannot be written")
        void keepsRestrictionWhenMarkFails() throws Exception {
            restrict(RestrictionDuration.TEN_MINUTES);
            Thread caller = Thread.currentThread();
            failChangeScript(call -> true, () -> caller);

            mvc.perform(as(delete(PATH + "/" + viewer.id()), streamer.id(), Role.STREAMER))
                    .andExpect(status().isServiceUnavailable())
                    .andExpect(jsonPath("$.code").value("CHAT_CONTROL_UNAVAILABLE"));

            assertThat(rows()).isEqualTo(1);
        }
    }

    @Nested
    @DisplayName("ChatRestrictionService.requireNotRestricted")
    class RequireNotRestricted {

        @Test
        @DisplayName("should reject when the end is still two seconds ahead")
        void rejectsBeforeEnd() {
            restrict(RestrictionDuration.TEN_MINUTES);
            moveEnd("SYS_EXTRACT_UTC(SYSTIMESTAMP) + INTERVAL '2' SECOND");

            BusinessException rejected = catchThrowableOfType(BusinessException.class,
                    () -> restrictions.requireNotRestricted(channelId, viewer.id()));

            assertThat(rejected.getCode()).isEqualTo(ErrorCode.CHANNEL_RESTRICTED);
        }

        @Test
        @DisplayName("should allow when the end has just been reached")
        void allowsAtEnd() {
            restrict(RestrictionDuration.TEN_MINUTES);
            moveEnd("SYS_EXTRACT_UTC(SYSTIMESTAMP)");

            restrictions.requireNotRestricted(channelId, viewer.id());

            assertThat(rows()).isEqualTo(1);
        }
    }

    @Nested
    @DisplayName("ChatRestrictionService.list")
    class ListRestrictions {

        // 막은 순서대로 1초씩 늦은 때를 적는다. 돌려주는 목록은 최근에 막은 순이다
        private List<Viewer> restrictMany(int count) {
            List<Viewer> newestFirst = new ArrayList<>();
            for (int i = 0; i < count; i++) {
                Viewer member = newViewer();
                restrictions.restrict(streamer.id(),
                        new RestrictMemberRequest(null, member.id(), "SEVEN_DAYS", "사유 " + i));
                jdbc.update("UPDATE chat_restriction SET restricted_at = TIMESTAMP '2026-12-01 00:00:00'"
                        + " + NUMTODSINTERVAL(?, 'SECOND') WHERE member_id = ?", i, member.id());
                newestFirst.addFirst(member);
            }
            return newestFirst;
        }

        private static List<Long> ids(List<Viewer> members) {
            return members.stream().map(Viewer::id).toList();
        }

        @Test
        @DisplayName("should return the 20 most recent with current nicknames and the rest on the next page when 21 members are restricted")
        void pagesByMostRecent() {
            List<Viewer> newestFirst = restrictMany(21);
            String renamed = "영희" + UniqueSuffix.next();
            jdbc.update("UPDATE member SET nickname = ? WHERE id = ?", renamed, newestFirst.getFirst().id());

            ChatRestrictionsResponse first = restrictions.list(streamer.id(), 0, null);
            ChatRestrictionsResponse rest = restrictions.list(streamer.id(), 20, null);

            assertThat(first.items()).extracting(ChatRestrictionItem::memberId)
                    .containsExactlyElementsOf(ids(newestFirst.subList(0, 20)));
            assertThat(first.hasMore()).isTrue();
            assertThat(first.items().getFirst()).satisfies(item -> {
                assertThat(item.nickname()).isEqualTo(renamed);
                assertThat(item.reason()).isEqualTo("사유 20");
                assertThat(item.restrictedAt().toInstant()).isEqualTo("2026-12-01T00:00:20Z");
                assertThat(item.expiresAt()).isNotNull();
            });
            assertThat(rest.items()).extracting(ChatRestrictionItem::memberId)
                    .containsExactly(newestFirst.getLast().id());
            assertThat(rest.hasMore()).isFalse();
        }

        @Test
        @DisplayName("should report no more when exactly 20 members are restricted")
        void reportsNoMoreAtPageSize() {
            restrictMany(20);

            ChatRestrictionsResponse page = restrictions.list(streamer.id(), 0, null);

            assertThat(page.items()).hasSize(20);
            assertThat(page.hasMore()).isFalse();
        }

        @Test
        @DisplayName("should return only matching current nicknames when a nickname filter is given")
        void filtersByCurrentNickname() {
            List<Viewer> members = restrictMany(2);
            String suffix = UniqueSuffix.next();
            jdbc.update("UPDATE member SET nickname = ? WHERE id = ?", "Yuna" + suffix, members.getFirst().id());

            assertThat(restrictions.list(streamer.id(), 0, "yuna").items())
                    .extracting(ChatRestrictionItem::nickname).containsExactly("Yuna" + suffix);
        }

        @Test
        @DisplayName("should leave out the member when the end has just been reached")
        void leavesOutEnded() {
            restrict(RestrictionDuration.TEN_MINUTES);
            moveEnd("SYS_EXTRACT_UTC(SYSTIMESTAMP)");

            assertThat(rows()).isEqualTo(1);
            assertThat(restrictions.list(streamer.id(), 0, null).items()).isEmpty();
        }

        @Test
        @DisplayName("should accept a 12 character filter and reject 13 with INVALID_INPUT when filtering")
        void limitsFilterLength() {
            assertThat(restrictions.list(streamer.id(), 0, "가".repeat(12)).items()).isEmpty();

            BusinessException rejected = catchThrowableOfType(BusinessException.class,
                    () -> restrictions.list(streamer.id(), 0, "가".repeat(13)));

            assertThat(rejected.getCode()).isEqualTo(ErrorCode.INVALID_INPUT);
        }
    }

    @Nested
    @DisplayName("DonationService.donate")
    class Donate {

        // 보유·적립 잔액, 원장 줄 수, 후원 줄 수
        private List<Long> money() {
            return List.of(
                    number("SELECT balance FROM point_account WHERE type = 'HOLD' AND member_id = ?", viewer.id()),
                    number("SELECT COUNT(*) FROM point_account WHERE type = 'EARN' AND member_id = ?", streamer.id()),
                    number("SELECT COUNT(*) FROM point_ledger l JOIN point_account a ON a.id = l.account_id"
                            + " WHERE a.member_id IN (?, ?)", viewer.id(), streamer.id()),
                    number("SELECT COUNT(*) FROM donation WHERE donor_member_id = ?", viewer.id()));
        }

        private long number(String sql, Object... values) {
            return jdbc.queryForObject(sql, Long.class, values);
        }

        @Test
        @DisplayName("should answer 403 CHANNEL_RESTRICTED and leave balances, ledger and donations unchanged when the member is restricted")
        void rejectsRestrictedDonor() throws Exception {
            givePoints(5000);
            restrictUntilFixedEnd();

            donate(UUID.randomUUID().toString())
                    .andExpect(status().isForbidden())
                    .andExpect(jsonPath("$.code").value("CHANNEL_RESTRICTED"))
                    .andExpect(jsonPath("$.message").value(FIXED_END_TEXT));

            assertThat(money()).containsExactly(5000L, 0L, 0L, 0L);
        }

        @Test
        @DisplayName("should replay the same rejection when the same key is sent again after the release")
        void replaysRejection() throws Exception {
            givePoints(5000);
            restrict(RestrictionDuration.PERMANENT);
            String key = UUID.randomUUID().toString();
            String first = donate(key).andExpect(status().isForbidden())
                    .andReturn().getResponse().getContentAsString();
            restrictions.release(streamer.id(), viewer.id());

            String replay = donate(key).andExpect(status().isForbidden())
                    .andReturn().getResponse().getContentAsString();

            assertThat(replay).isEqualTo(first).contains("CHANNEL_RESTRICTED");
            assertThat(money()).containsExactly(5000L, 0L, 0L, 0L);
        }

        private static final String BANNED_BODY = "{\"amount\":1000,\"message\":\"이건 b a d말 이야\"}";

        @Test
        @DisplayName("should accept a donation without a message when the channel has a banned word")
        void acceptsEmptyMessage() throws Exception {
            givePoints(5000);
            bannedWords.register(streamer.id(), "Bad 말");

            donate(UUID.randomUUID().toString(), "{\"amount\":1000}").andExpect(status().isCreated());
            donate(UUID.randomUUID().toString(), "{\"amount\":1000,\"message\":\" \"}").andExpect(status().isCreated());

            assertThat(money()).containsExactly(3000L, 1L, 4L, 2L);
        }

        @Test
        @DisplayName("should answer 400 BANNED_WORD and leave balances ledger and donations unchanged when the message has a banned word")
        void rejectsBannedWord() throws Exception {
            givePoints(5000);
            bannedWords.register(streamer.id(), "Bad 말");

            donate(UUID.randomUUID().toString(), BANNED_BODY)
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.code").value("BANNED_WORD"))
                    .andExpect(jsonPath("$.message").value("사용할 수 없는 단어가 있습니다"));

            assertThat(money()).containsExactly(5000L, 0L, 0L, 0L);
        }

        @Test
        @DisplayName("should replay the same BANNED_WORD rejection when the same key is sent again after the word is deleted")
        void replaysBannedWord() throws Exception {
            givePoints(5000);
            long id = bannedWords.register(streamer.id(), "Bad 말").id();
            String key = UUID.randomUUID().toString();
            String first = donate(key, BANNED_BODY).andExpect(status().isBadRequest())
                    .andReturn().getResponse().getContentAsString();
            bannedWords.delete(streamer.id(), id);

            String replay = donate(key, BANNED_BODY).andExpect(status().isBadRequest())
                    .andReturn().getResponse().getContentAsString();

            assertThat(replay).isEqualTo(first).contains("BANNED_WORD");
            assertThat(money()).containsExactly(5000L, 0L, 0L, 0L);
        }
    }

    @Nested
    @DisplayName("StudioChatRestrictionController")
    class Controller {

        @Test
        @DisplayName("should answer 400 INVALID_INPUT when the duration is missing, unknown or the number 0")
        void rejectsUnknownDuration() throws Exception {
            for (String duration : List.of("", ",\"duration\":\"FOREVER\"", ",\"duration\":0")) {
                postRestriction("{\"memberId\":" + viewer.id() + duration + "}")
                        .andExpect(status().isBadRequest())
                        .andExpect(jsonPath("$.code").value("INVALID_INPUT"));
            }
            assertThat(rows()).isZero();
        }

        @Test
        @DisplayName("should answer 400 INVALID_INPUT and restrict nobody when the member id is a decimal")
        void rejectsDecimalMemberId() throws Exception {
            postRestriction("{\"memberId\":" + viewer.id() + ".9,\"duration\":\"PERMANENT\"}")
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.code").value("INVALID_INPUT"));

            assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM chat_restriction WHERE channel_id = ?",
                    Integer.class, channelId)).isZero();
        }

        @Test
        @DisplayName("should answer 403 on list, restrict and release when the member is not a streamer")
        void rejectsNonStreamer() throws Exception {
            Viewer target = newViewer();
            for (MockHttpServletRequestBuilder request : List.of(get(PATH), delete(PATH + "/" + target.id()),
                    post(PATH).contentType(MediaType.APPLICATION_JSON)
                            .content("{\"memberId\":" + target.id() + ",\"duration\":\"TEN_MINUTES\"}"))) {
                mvc.perform(as(request, viewer.id(), Role.MEMBER)).andExpect(status().isForbidden())
                        .andExpect(jsonPath("$.code").value("FORBIDDEN"));
            }
        }

        @Test
        @DisplayName("should answer 403 when the expected member differs from the logged-in member")
        void rejectsSwitchedMember() throws Exception {
            mvc.perform(as(get(PATH).header("X-Studio-Member-Id", streamer.id()), streamer.id(), Role.STREAMER))
                    .andExpect(status().isOk());

            mvc.perform(as(get(PATH).header("X-Studio-Member-Id", viewer.id()), streamer.id(), Role.STREAMER))
                    .andExpect(status().isForbidden())
                    .andExpect(jsonPath("$.code").value("FORBIDDEN"));
        }
    }
}
