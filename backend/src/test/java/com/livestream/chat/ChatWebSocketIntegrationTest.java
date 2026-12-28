package com.livestream.chat;

import com.livestream.follow.FollowMapper;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.livestream.LiveStreamingApplication;
import com.livestream.TestcontainersConfiguration;
import com.livestream.broadcast.BroadcastService;
import com.livestream.donation.DonationService;
import com.livestream.member.ChangeNicknameRequest;
import com.livestream.member.ChangePasswordRequest;
import com.livestream.member.MemberMapper;
import com.livestream.member.MemberService;
import com.livestream.member.SignUpRequest;
import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import jakarta.servlet.http.Cookie;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.ThreadLocalRandom;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.context.annotation.Import;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.data.redis.core.RedisCallback;
import org.springframework.data.redis.RedisConnectionFailureException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.session.FindByIndexNameSessionRepository;
import org.springframework.session.Session;
import org.springframework.session.SessionRepository;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.http.MediaType;
import org.springframework.http.server.ServletServerHttpRequest;
import org.springframework.http.server.ServletServerHttpResponse;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.mock.web.MockHttpSession;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.oracle.OracleContainer;
import org.junit.jupiter.api.TestInstance;

@SpringBootTest
@AutoConfigureMockMvc
@Import(TestcontainersConfiguration.class)
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class ChatWebSocketIntegrationTest {

    private static final ObjectMapper OBJECT_MAPPER = new ObjectMapper();
    private static final String NORMALIZED_TEXT = "안 녕";

    @Autowired
    private ChatWebSocketHandler firstHandler;

    @Autowired
    private ChatHandshakeInterceptor firstHandshake;

    @Autowired
    private ChatService firstChatService;

    @Autowired
    private BroadcastService broadcastService;

    @MockitoSpyBean
    private StringRedisTemplate redis;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private MemberService memberService;

    @Autowired
    private MemberMapper memberMapper;

    @Autowired
    private ChatRestrictionMapper restrictionMapper;

    @Autowired private ChatSettingsService settings;
    @Autowired private ChatBannedWordService bannedWords;
    @Autowired private FollowMapper followMapper;

    @Autowired
    private DonationService donationService;

    @Autowired
    private PlatformTransactionManager transactionManager;

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private FindByIndexNameSessionRepository<? extends Session> sessionRepository;

    @Autowired
    private OracleContainer oracle;

    @Autowired
    @Qualifier("redisContainer")
    private GenericContainer<?> redisContainer;

    private ConfigurableApplicationContext secondContext;
    private ChatWebSocketHandler secondHandler;
    private ChatService secondChatService;
    private final List<SessionCapture> openedSessions = new ArrayList<>();

    @BeforeAll
    void startSecondApplicationContext() {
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

    @AfterEach
    void closeConnectionsAndSecondContext() {
        for (SessionCapture capture : openedSessions) {
            ChatWebSocketHandler owner = capture.handler();
            owner.afterConnectionClosed(capture.session(), CloseStatus.NORMAL);
        }
        openedSessions.clear();
    }

    @AfterAll
    void closeSecondContext() {
        if (secondContext != null) {
            secondContext.close();
        }
    }

    private long newChannelId() {
        return ThreadLocalRandom.current().nextLong(10_000, Long.MAX_VALUE);
    }

    private long newMemberId() {
        String suffix = UUID.randomUUID().toString().replace("-", "");
        String email = "chat" + suffix + "@example.com";
        String nickname = "chat" + suffix.substring(0, 8);
        jdbcTemplate.update("INSERT INTO member (email, password_hash, nickname, role) VALUES (?, 'x', ?, 'MEMBER')",
                email, nickname);
        return jdbcTemplate.queryForObject("SELECT id FROM member WHERE email = ?", Long.class, email);
    }

    private long newChannelIdFor(long memberId) {
        jdbcTemplate.update("INSERT INTO channel (member_id, name) VALUES (?, '테스트 채널')", memberId);
        return jdbcTemplate.queryForObject("SELECT id FROM channel WHERE member_id = ?", Long.class, memberId);
    }

    private String nickname(long memberId) {
        return jdbcTemplate.queryForObject("SELECT nickname FROM member WHERE id = ?", String.class, memberId);
    }

    private SessionCapture session(ChatWebSocketHandler handler, long channelId, Long memberId) throws Exception {
        WebSocketSession session = mock(WebSocketSession.class);
        String sessionId = memberId == null ? null : createActiveSession();
        when(session.getId()).thenReturn(UUID.randomUUID().toString());
        when(session.getAttributes()).thenReturn(memberId == null
                ? Map.of("channelId", channelId)
                : Map.of("channelId", channelId, "memberId", memberId, "sessionId", sessionId));
        when(session.isOpen()).thenReturn(true);
        BlockingQueue<String> received = new LinkedBlockingQueue<>();
        doAnswer(invocation -> {
            TextMessage message = invocation.getArgument(0);
            received.add(message.getPayload());
            return null;
        }).when(session).sendMessage(any());
        return new SessionCapture(handler, session, received);
    }

    @SuppressWarnings("unchecked")
    private String createActiveSession() {
        SessionRepository<Session> repository = (SessionRepository<Session>) sessionRepository;
        Session session = repository.createSession();
        repository.save(session);
        return session.getId();
    }

    private String loginSessionId(String email) throws Exception {
        MvcResult result = mockMvc.perform(post("/api/auth/login")
                        .header("Origin", "http://localhost:8000")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("email", email, "password", "abcd1234"))))
                .andReturn();
        String cookie = result.getResponse().getCookie("SESSION").getValue();
        return new String(java.util.Base64.getDecoder().decode(cookie), StandardCharsets.UTF_8);
    }

    private void logoutSession(String sessionId) throws Exception {
        String cookieValue = java.util.Base64.getEncoder().encodeToString(sessionId.getBytes(StandardCharsets.UTF_8));
        mockMvc.perform(post("/api/auth/logout")
                .header("Origin", "http://localhost:8000")
                .cookie(new Cookie("SESSION", cookieValue)));
    }

    private SessionCapture open(ChatWebSocketHandler handler, long channelId, long memberId, String sessionId)
            throws Exception {
        redis.opsForValue().setIfAbsent("chat:live:" + channelId, Long.toString(channelId));
        WebSocketSession session = mock(WebSocketSession.class);
        when(session.getId()).thenReturn(UUID.randomUUID().toString());
        when(session.getAttributes()).thenReturn(Map.of(
                "channelId", channelId, "memberId", memberId, "sessionId", sessionId));
        when(session.isOpen()).thenReturn(true);
        BlockingQueue<String> received = new LinkedBlockingQueue<>();
        doAnswer(invocation -> {
            TextMessage message = invocation.getArgument(0);
            received.add(message.getPayload());
            return null;
        }).when(session).sendMessage(any());
        SessionCapture capture = new SessionCapture(handler, session, received);
        handler.afterConnectionEstablished(session);
        openedSessions.add(capture);
        return capture;
    }

    private SessionCapture open(ChatWebSocketHandler handler, long channelId, Long memberId) throws Exception {
        redis.opsForValue().setIfAbsent("chat:live:" + channelId, Long.toString(channelId));
        SessionCapture capture = session(handler, channelId, memberId);
        handler.afterConnectionEstablished(capture.session());
        openedSessions.add(capture);
        return capture;
    }

    private void send(ChatWebSocketHandler handler, WebSocketSession session, String text) throws Exception {
        handler.handleTextMessage(session, new TextMessage(OBJECT_MAPPER.writeValueAsString(Map.of("text", text))));
    }

    private SessionCapture openThroughHandshake(ChatWebSocketHandler handler, long channelId, Long memberId)
            throws Exception {
        ChatHandshakeInterceptor handshake = handler == firstHandler
                ? firstHandshake : secondContext.getBean(ChatHandshakeInterceptor.class);
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/ws/chat");
        request.setQueryString("channelId=" + channelId);
        request.addHeader("Origin", "http://localhost:8000");
        if (memberId != null) {
            request.setUserPrincipal(() -> memberId.toString());
            request.setSession(new MockHttpSession(null, createActiveSession()));
        }
        Map<String, Object> attributes = new HashMap<>();
        assertThat(handshake.beforeHandshake(new ServletServerHttpRequest(request),
                new ServletServerHttpResponse(new MockHttpServletResponse()), handler, attributes)).isTrue();

        SessionCapture capture = session(handler, channelId, null);
        when(capture.session().getAttributes()).thenReturn(attributes);
        handler.afterConnectionEstablished(capture.session());
        openedSessions.add(capture);
        return capture;
    }

    private JsonNode takeMessage(SessionCapture capture) throws Exception {
        String payload = capture.received().poll(5, TimeUnit.SECONDS);
        assertThat(payload).as("WebSocket message").isNotNull();
        return OBJECT_MAPPER.readTree(payload);
    }

    private static String rateKey(long memberId) {
        return "chat:rate:" + memberId;
    }

    private void seedRecentMessages(long memberId, long... agesInMillis) {
        long now = redis.execute((RedisCallback<Long>) connection -> connection.serverCommands().time(TimeUnit.MILLISECONDS));
        for (int i = 0; i < agesInMillis.length; i++) {
            redis.opsForZSet().add(rateKey(memberId), "prior-" + i, now - agesInMillis[i]);
        }
        redis.expire(rateKey(memberId), Duration.ofSeconds(7));
    }

    private void assertRateLimitActive(ChatService service, long channelId) {
        long memberId = newMemberId();
        String sessionId = createActiveSession();
        redis.opsForValue().set("member:nickname:" + memberId, nickname(memberId));
        seedRecentMessages(memberId, 0, 0, 0, 0, 0);

        assertThat(service.send(channelId, memberId, sessionId, "제한 적용 확인", false))
                .as("Rate limit must be active before exercising simultaneous delivery")
                .isEqualTo(ChatSendResult.RATE_LIMITED);
    }

    private int subscriberCount(long channelId) throws Exception {
        String channel = "chat:" + channelId;
        try (Socket socket = new Socket(redisContainer.getHost(), redisContainer.getMappedPort(6379));
             BufferedWriter writer = new BufferedWriter(
                     new OutputStreamWriter(socket.getOutputStream(), StandardCharsets.UTF_8));
             BufferedReader reader = new BufferedReader(
                     new InputStreamReader(socket.getInputStream(), StandardCharsets.UTF_8))) {
            writer.write("*3\r\n$6\r\nPUBSUB\r\n$6\r\nNUMSUB\r\n$" + channel.length()
                    + "\r\n" + channel + "\r\n");
            writer.flush();
            reader.readLine(); // two-element array
            reader.readLine(); // channel bulk string size
            reader.readLine(); // channel
            return Integer.parseInt(reader.readLine().substring(1));
        }
    }

    private void awaitSubscriberCount(long channelId, int expected) throws Exception {
        long deadline = System.nanoTime() + Duration.ofSeconds(5).toNanos();
        int actual;
        do {
            actual = subscriberCount(channelId);
            if (actual == expected) {
                return;
            }
            Thread.sleep(25);
        } while (System.nanoTime() < deadline);
        assertThat(actual).isEqualTo(expected);
    }

    private record SessionCapture(ChatWebSocketHandler handler, WebSocketSession session,
                                  BlockingQueue<String> received) {
    }

    @Nested
    @DisplayName("recent chat")
    class RecentChat {
        private final long member = newMemberId();
        private final long channel = newChannelIdFor(member);
        private final long broadcast = newChannelId();
        private final String live = "chat:live:" + channel;
        private final String stream = "chat:log:" + broadcast;
        private final String login = createActiveSession();

        @org.junit.jupiter.api.BeforeEach
        void markLive() {
            redis.opsForValue().set(live, Long.toString(broadcast));
        }

        @AfterEach
        void clearHistory() {
            redis.delete(List.of(live, stream, "chat:log:" + (broadcast - 1)));
        }

        private SessionCapture join(ChatWebSocketHandler handler) throws Exception {
            var handshake = handler == firstHandler ? firstHandshake : secondContext.getBean(ChatHandshakeInterceptor.class);
            var request = new MockHttpServletRequest("GET", "/ws/chat");
            request.setQueryString("channelId=" + channel + "&recent=true");
            request.addHeader("Origin", "http://localhost:8000");
            var attributes = new HashMap<String, Object>();
            assertThat(handshake.beforeHandshake(new ServletServerHttpRequest(request),
                    new ServletServerHttpResponse(new MockHttpServletResponse()), handler, attributes)).isTrue();
            var capture = session(handler, channel, null);
            when(capture.session().getAttributes()).thenReturn(attributes);
            handler.afterConnectionEstablished(capture.session());
            openedSessions.add(capture);
            return capture;
        }

        private void chat(ChatService service, String text) {
            assertThat(service.send(channel, member, login, text, true)).isEqualTo(ChatSendResult.SENT);
        }

        private void donate(long donor, String text) {
            firstChatService.publishDonation(channel, broadcast, donor, "하늘", 1000L, text);
        }

        private JsonNode messages(String payload) throws Exception {
            var frame = objectMapper.readTree(payload);
            assertThat(frame.path("type").asText()).isEqualTo("RECENT");
            return frame.path("messages");
        }

        private List<String> texts(JsonNode messages) {
            var texts = new ArrayList<String>();
            messages.forEach(item -> texts.add(item.path("text").asText()));
            return texts;
        }

        private String history() {
            return firstChatService.recent(channel).orElseThrow();
        }

        @Test
        @DisplayName("should send the last fifty chats and donations in order when a guest joins after sixty messages")
        void mixedHistory() throws Exception {
            for (int i = 1; i <= 60; i++) {
                if (i % 15 == 0) chat(secondChatService, "글" + i);
                else donate(member, "글" + i);
            }
            var viewer = join(firstHandler);
            var history = messages(viewer.received().poll(5, TimeUnit.SECONDS));
            assertThat(texts(history)).containsExactlyElementsOf(java.util.stream.IntStream.rangeClosed(11, 60)
                    .mapToObj(i -> "글" + i).toList());
            assertThat(history.get(4).path("type").asText()).isEqualTo("CHAT");
            assertThat(history.get(4).path("badge").asText()).isEqualTo("STREAMER");
            assertThat(history.get(0).path("amount").asLong()).isEqualTo(1000L);
            for (var entry : history) {
                String id = entry.path("id").asText();
                assertThat(id).matches("[0-9]+-[0-9]+");
                assertThat(entry.path("sentAt").asLong()).isEqualTo(Long.parseLong(id.split("-")[0]));
            }
            chat(secondChatService, "새 글");
            assertThat(takeMessage(viewer).path("text").asText()).isEqualTo("새 글");
        }

        @Test
        @DisplayName("should send all three messages when only three were published")
        void shortHistory() throws Exception {
            chat(firstChatService, "하나");
            donate(member, "둘");
            chat(secondChatService, "셋");
            var viewer = join(secondHandler);
            assertThat(texts(messages(viewer.received().poll(5, TimeUnit.SECONDS)))).containsExactly("하나", "둘", "셋");
        }

        @Test
        @DisplayName("should deliver every live chat once alongside the snapshot when two servers publish during entry")
        void joinsDuringPublishing() throws Exception {
            chat(firstChatService, "첫 글");
            var readStarted = new CountDownLatch(1);
            var release = new CountDownLatch(1);
            doAnswer(call -> {
                readStarted.countDown();
                assertThat(release.await(5, TimeUnit.SECONDS)).isTrue();
                return call.callRealMethod();
            }).when(redis).execute(any(org.springframework.data.redis.core.script.RedisScript.class), eq(List.of(live)),
                    any(Object[].class));

            var viewer = join(firstHandler);
            try {
                assertThat(readStarted.await(3, TimeUnit.SECONDS)).isTrue();
                chat(secondChatService, "둘");
                chat(firstChatService, "셋");
                chat(secondChatService, "넷");
                assertThat(subscriberCount(channel)).isEqualTo(1);
            } finally {
                release.countDown();
            }
            var liveEvents = new ArrayList<JsonNode>();
            JsonNode snapshot = null;
            for (int i = 0; i < 4; i++) {
                var frame = takeMessage(viewer);
                if (frame.path("type").asText().equals("RECENT")) snapshot = frame.path("messages");
                else liveEvents.add(frame);
            }
            assertThat(texts(snapshot)).containsExactly("첫 글", "둘", "셋", "넷");
            assertThat(liveEvents).containsExactlyInAnyOrder(snapshot.get(1), snapshot.get(2), snapshot.get(3));
        }

        @Test
        @DisplayName("should fill fifty visible slots from older messages when a hide precedes a new chat by the same member")
        void hidesOnlyEarlierEntries() throws Exception {
            for (int i = 1; i <= 49; i++) donate(member + 1, "글" + i);
            chat(firstChatService, "가릴 채팅");
            donate(member, "가릴 후원");
            firstChatService.publishHide(channel, member);
            chat(secondChatService, "다시 쓴 글");
            var visible = texts(messages(history()));
            assertThat(visible).hasSize(50).startsWith("글1", "글2").endsWith("글49", "다시 쓴 글")
                    .doesNotContain("가릴 채팅", "가릴 후원");
        }

        @Test
        @DisplayName("should publish without adding to the new broadcast when an earlier donation commits late")
        void lateDonation() throws Exception {
            var viewer = join(firstHandler);
            firstChatService.publishDonation(channel, broadcast - 1, member, "하늘", 1000L, "이전");
            var event = takeMessage(viewer);
            assertThat(event.path("type").asText()).isEqualTo("DONATION");
            assertThat(event.has("id")).isFalse();
            assertThat(redis.hasKey(stream)).isFalse();
            assertThat(redis.hasKey("chat:log:" + (broadcast - 1))).isFalse();
        }

        @Test
        @DisplayName("should return the newest fifty when the stream has fifty and then fifty one messages")
        void fiftyAndFiftyOne() throws Exception {
            for (int i = 1; i <= 50; i++) donate(member, "글" + i);
            assertThat(texts(messages(history()))).hasSize(50).startsWith("글1").endsWith("글50");
            donate(member, "글51");
            assertThat(texts(messages(history()))).hasSize(50).startsWith("글2").endsWith("글51");
        }

        @Test
        @DisplayName("should retain the newest ten thousand records when the ten thousandth and next messages arrive")
        void trimsStream() throws Exception {
            for (int i = 1; i <= 9999; i++) donate(member, "글" + i);
            chat(firstChatService, "글10000");
            assertThat(redis.opsForStream().size(stream)).isEqualTo(10000L);
            chat(secondChatService, "글10001");
            var rows = redis.opsForStream().range(stream, org.springframework.data.domain.Range.unbounded());
            assertThat(rows).hasSize(10000);
            assertThat(rows.getFirst().getValue().get("text")).isEqualTo("글2");
            assertThat(rows.getLast().getValue().get("text")).isEqualTo("글10001");
        }

        @Test
        @DisplayName("should keep the newest messages within sixty four KiB when messages approach four KiB")
        void trimsByBytes() throws Exception {
            for (int i = 1; i <= 50; i++) donate(member, "한".repeat(1310) + i);
            var viewer = join(secondHandler);
            String payload = viewer.received().poll(5, TimeUnit.SECONDS);
            assertThat(payload.getBytes(StandardCharsets.UTF_8).length).isLessThanOrEqualTo(65536);
            assertThat(texts(messages(payload))).hasSize(16).startsWith("한".repeat(1310) + "35")
                    .endsWith("한".repeat(1310) + "50");
            chat(firstChatService, "새 글");
            assertThat(takeMessage(viewer).path("text").asText()).isEqualTo("새 글");
            org.mockito.Mockito.verify(viewer.session(), org.mockito.Mockito.never()).close(any());
        }

        @Test
        @DisplayName("should keep the full frame at sixty four KiB and drop the oldest at one byte over when text uses UTF-8")
        void exactFrameLimit() throws Exception {
            for (int i = 1; i <= 16; i++) donate(member, "한".repeat(1300));
            donate(member, "a");
            int padding = 65536 - history().getBytes(StandardCharsets.UTF_8).length;
            assertThat(padding).isBetween(1, 4096);
            var latest = redis.opsForStream().reverseRange(stream, org.springframework.data.domain.Range.unbounded(),
                    org.springframework.data.redis.connection.Limit.limit().count(1)).getFirst();
            redis.opsForStream().delete(stream, latest.getId());
            donate(member, "a".repeat(padding + 1));
            String full = history();
            assertThat(full.getBytes(StandardCharsets.UTF_8).length).isEqualTo(65536);
            assertThat(messages(full)).hasSize(17);
            var last = redis.opsForStream().reverseRange(stream, org.springframework.data.domain.Range.unbounded(),
                    org.springframework.data.redis.connection.Limit.limit().count(1)).getFirst();
            redis.opsForStream().delete(stream, last.getId());
            donate(member, "a".repeat(padding + 2));
            assertThat(messages(history())).hasSize(16);
        }

        @Test
        @DisplayName("should send only live events when the channel is offline or has no messages")
        void emptyAndOffline() throws Exception {
            assertThat(firstChatService.recent(channel)).isEmpty();
            donate(member, "지난 글");
            redis.delete(live);
            assertThat(firstChatService.recent(channel)).isEmpty();
            var viewer = join(firstHandler);
            firstChatService.publishHide(channel, member);
            assertThat(takeMessage(viewer).path("type").asText()).isEqualTo("HIDE");
            assertThat(viewer.received()).isEmpty();
        }

        @Test
        @DisplayName("should deliver chat without an id when the stream rejects writes")
        void writeFailure() throws Exception {
            redis.opsForValue().set(stream, "wrong type");
            var viewer = session(firstHandler, channel, null);
            firstHandler.afterConnectionEstablished(viewer.session());
            openedSessions.add(viewer);
            chat(secondChatService, "실시간");
            var event = takeMessage(viewer);
            assertThat(event.path("text").asText()).isEqualTo("실시간");
            assertThat(event.has("id")).isFalse();
            assertThat(redis.opsForValue().get(stream)).isEqualTo("wrong type");
            assertThat(firstChatService.recent(channel)).isEmpty();
        }

        @Test
        @DisplayName("should keep receiving live chat without a retry when reading history fails")
        void readFailure() throws Exception {
            var attempted = new CountDownLatch(1);
            doAnswer(call -> {
                attempted.countDown();
                throw new RedisConnectionFailureException("test read failure");
            }).when(redis).execute(any(org.springframework.data.redis.core.script.RedisScript.class), eq(List.of(live)),
                    any(Object[].class));
            var viewer = join(firstHandler);
            assertThat(attempted.await(3, TimeUnit.SECONDS)).isTrue();
            chat(secondChatService, "실시간");
            assertThat(takeMessage(viewer).path("text").asText()).isEqualTo("실시간");
            org.mockito.Mockito.verify(viewer.session(), org.mockito.Mockito.never()).close(any());
            org.mockito.Mockito.verify(redis).execute(any(org.springframework.data.redis.core.script.RedisScript.class),
                    eq(List.of(live)), any(Object[].class));
        }
    }

    @Nested
    @DisplayName("DonationService.donate")
    class DonationNotices {

        private long liveChannel() {
            long channelId = newChannelIdFor(newMemberId());
            broadcastService.onAvailable("live/" + channelId);
            return channelId;
        }

        private record Donor(long id, String nickname, Cookie cookie) {
        }

        private Donor donorWithPoints(long points) throws Exception {
            String suffix = UUID.randomUUID().toString().substring(0, 8);
            String email = "donor" + suffix + "@example.com";
            String nickname = "후원" + suffix;
            long id = memberService.signUp(new SignUpRequest(email, "abcd1234", nickname)).id();
            if (points > 0) {
                jdbcTemplate.update("INSERT INTO point_account (member_id, type, balance) VALUES (?, 'HOLD', ?)", id, points);
                jdbcTemplate.update("""
                        INSERT INTO point_ledger (account_id, transfer_id, kind, amount, balance_after)
                        SELECT id, point_transfer_seq.NEXTVAL, 'CHARGE', ?, ? FROM point_account
                        WHERE member_id = ? AND type = 'HOLD'""", points, points, id);
            }
            String sessionId = loginSessionId(email);
            String cookie = java.util.Base64.getEncoder().encodeToString(sessionId.getBytes(StandardCharsets.UTF_8));
            return new Donor(id, nickname, new Cookie("SESSION", cookie));
        }

        private ResultActions donate(long channelId, Donor donor, String key) throws Exception {
            return mockMvc.perform(post("/api/channels/" + channelId + "/donations")
                    .header("Origin", "http://localhost:8000")
                    .cookie(donor.cookie())
                    .header("Idempotency-Key", key)
                    .contentType(MediaType.APPLICATION_JSON)
                    .content("""
                            {"amount":1000,"message":"응원해요"}
                            """));
        }

        private long committedTransfers(long donorId) {
            return jdbcTemplate.queryForObject("""
                    SELECT COUNT(*) FROM donation d
                    JOIN point_ledger sent ON sent.transfer_id = d.transfer_id AND sent.kind = 'DONATE'
                    JOIN point_ledger received ON received.transfer_id = d.transfer_id AND received.kind = 'RECEIVE'
                    WHERE d.donor_member_id = ? AND sent.amount = -1000 AND received.amount = 1000
                    """, Long.class, donorId);
        }

        @Test
        @DisplayName("should deliver the committed donation payload on both chat servers only for its channel")
        void deliversToBothServers() throws Exception {
            long channelId = liveChannel();
            long otherChannel = liveChannel();
            Donor donor = donorWithPoints(1000);
            SessionCapture first = open(firstHandler, channelId, null);
            SessionCapture second = open(secondHandler, channelId, null);
            SessionCapture other = open(secondHandler, otherChannel, null);
            awaitSubscriberCount(channelId, 2);
            awaitSubscriberCount(otherChannel, 1);

            donate(channelId, donor, UUID.randomUUID().toString()).andExpect(status().isCreated());

            JsonNode event = takeMessage(first);
            assertThat(takeMessage(second)).isEqualTo(event);
            assertThat(event.path("type").asText()).isEqualTo("DONATION");
            assertThat(event.path("nickname").asText()).isEqualTo(donor.nickname());
            assertThat(event.path("amount").asLong()).isEqualTo(1000);
            assertThat(event.path("text").asText()).isEqualTo("응원해요");
            assertThat(event.path("badge").isNull()).isTrue();
            assertThat(event.path("sentAt").asLong()).isPositive();
            assertThat(other.received().poll(300, TimeUnit.MILLISECONDS)).isNull();
        }

        @Test
        @DisplayName("should send no donation frame on either server when points are insufficient")
        void skipsInsufficientPoints() throws Exception {
            long channelId = liveChannel();
            Donor donor = donorWithPoints(0);
            SessionCapture first = open(firstHandler, channelId, null);
            SessionCapture second = open(secondHandler, channelId, null);
            awaitSubscriberCount(channelId, 2);

            donate(channelId, donor, UUID.randomUUID().toString())
                    .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("POINT_INSUFFICIENT"));

            assertThat(first.received().poll(300, TimeUnit.MILLISECONDS)).isNull();
            assertThat(second.received().poll(300, TimeUnit.MILLISECONDS)).isNull();
        }

        @Test
        @DisplayName("should send no donation frame before or after a rollback following the ledger writes")
        void skipsRolledBackDonation() throws Exception {
            long channelId = liveChannel();
            Donor donor = donorWithPoints(1000);
            SessionCapture viewer = open(firstHandler, channelId, null);
            awaitSubscriberCount(channelId, 1);

            IllegalStateException fail = new IllegalStateException("rollback after ledger writes");
            assertThatThrownBy(() -> new TransactionTemplate(transactionManager).executeWithoutResult(transaction -> {
                donationService.donate(donor.id(), channelId, 1000, "응원해요");
                assertThat(committedTransfers(donor.id())).isEqualTo(1);
                assertThat(viewer.received()).isEmpty();
                throw fail;
            })).isSameAs(fail);

            assertThat(committedTransfers(donor.id())).isZero();
            assertThat(viewer.received().poll(300, TimeUnit.MILLISECONDS)).isNull();
        }

        @Test
        @ExtendWith(OutputCaptureExtension.class)
        @DisplayName("should keep the created response and committed rows and warn when Redis publishing fails")
        void preservesDonationDuringPublishFailure(CapturedOutput logs) throws Exception {
            long channelId = liveChannel();
            Donor donor = donorWithPoints(1000);
            doThrow(new RedisConnectionFailureException("test publish failure"))
                    .when(redis).execute(any(RedisScript.class), eq(List.of("chat:live:" + channelId)), any(Object[].class));

            donate(channelId, donor, UUID.randomUUID().toString()).andExpect(status().isCreated());

            assertThat(committedTransfers(donor.id())).isEqualTo(1);
            assertThat(logs.getAll()).containsPattern("WARN[^\r\n]*could not publish donation notification");
        }

        @Test
        @DisplayName("should publish exactly once when the successful donation key is replayed")
        void skipsSuccessfulReplay() throws Exception {
            long channelId = liveChannel();
            Donor donor = donorWithPoints(2000);
            SessionCapture viewer = open(secondHandler, channelId, null);
            awaitSubscriberCount(channelId, 1);
            String key = UUID.randomUUID().toString();

            var first = donate(channelId, donor, key).andExpect(status().isCreated()).andReturn().getResponse();
            var replay = donate(channelId, donor, key).andExpect(status().isCreated()).andReturn().getResponse();

            assertThat(replay.getContentAsString()).isEqualTo(first.getContentAsString());
            assertThat(takeMessage(viewer).path("type").asText()).isEqualTo("DONATION");
            assertThat(viewer.received().poll(300, TimeUnit.MILLISECONDS)).isNull();
        }

        @Test
        @DisplayName("should notify without changing the chat rate records when five messages fill the window")
        void skipsChatRateCounting() throws Exception {
            long channelId = liveChannel();
            Donor donor = donorWithPoints(1000);
            SessionCapture viewer = open(secondHandler, channelId, null);
            SessionCapture sender = open(firstHandler, channelId, donor.id());
            awaitSubscriberCount(channelId, 2);
            for (int i = 0; i < 5; i++) {
                send(firstHandler, sender.session(), "채팅 " + i);
                assertThat(takeMessage(viewer).path("type").asText()).isEqualTo("CHAT");
                assertThat(takeMessage(sender).path("type").asText()).isEqualTo("CHAT");
            }
            var before = redis.opsForZSet().rangeWithScores(rateKey(donor.id()), 0, -1);
            assertThat(before).hasSize(5);
            send(firstHandler, sender.session(), "채팅 제한 확인");
            assertThat(takeMessage(sender).path("code").asText()).isEqualTo("RATE_LIMITED");

            donate(channelId, donor, UUID.randomUUID().toString()).andExpect(status().isCreated());

            assertThat(takeMessage(viewer).path("type").asText()).isEqualTo("DONATION");
            assertThat(redis.opsForZSet().rangeWithScores(rateKey(donor.id()), 0, -1)).isEqualTo(before);
        }
    }

    @Nested
    @DisplayName("ChatWebSocketHandler.afterConnectionEstablished")
    class ConnectionEstablished {

        @Test
        @DisplayName("should subscribe to the channel when its first local connection opens")
        void subscribesOnFirstConnection() throws Exception {
            long channelId = newChannelId();

            open(firstHandler, channelId, null);

            awaitSubscriberCount(channelId, 1);
        }
    }

    @Nested
    @DisplayName("chat participants")
    class Participants {

        @Test
        @DisplayName("should count two unique chat participants when one sends three messages and the other sends one")
        void countsUniqueMembers() {
            long channelId = newChannelId();
            redis.opsForValue().set("chat:live:" + channelId, "true");
            long streamer = newMemberId();
            long member = newMemberId();
            String streamerSession = createActiveSession();
            for (int i = 0; i < 3; i++) {
                assertThat(firstChatService.send(channelId, streamer, streamerSession, "방송 채팅 " + i, true))
                        .isEqualTo(ChatSendResult.SENT);
            }
            assertThat(firstChatService.send(channelId, member, createActiveSession(), "시청자 채팅", false))
                    .isEqualTo(ChatSendResult.SENT);

            assertThat(redis.opsForSet().size("chat:participants:" + channelId)).isEqualTo(2);
        }
    }

    @Nested
    @DisplayName("ChatService.send")
    class Send {

        @Test
        @DisplayName("should broadcast the streamer badge to all room connections when the channel owner sends a message")
        void publishesStreamerBadgeToRoom() throws Exception {
            long ownerId = newMemberId();
            long channelId = newChannelIdFor(ownerId);
            broadcastService.onAvailable("live/" + channelId);
            SessionCapture owner = openThroughHandshake(firstHandler, channelId, ownerId);
            SessionCapture viewer = openThroughHandshake(firstHandler, channelId, newMemberId());
            SessionCapture remoteViewer = openThroughHandshake(secondHandler, channelId, null);

            send(firstHandler, owner.session(), "방송 시작");

            assertThat(List.of(takeMessage(owner), takeMessage(viewer), takeMessage(remoteViewer)))
                    .extracting(message -> message.path("badge").asText())
                    .containsExactly("STREAMER", "STREAMER", "STREAMER");
        }

        @Test
        @DisplayName("should publish a null badge when a streamer sends a message in another channel")
        void publishesNullBadgeInAnotherChannel() throws Exception {
            long visitingStreamer = newMemberId();
            newChannelIdFor(visitingStreamer);
            long channelId = newChannelIdFor(newMemberId());
            broadcastService.onAvailable("live/" + channelId);
            SessionCapture sender = openThroughHandshake(firstHandler, channelId, visitingStreamer);

            send(firstHandler, sender.session(), "다른 방송에 인사");

            assertThat(takeMessage(sender).path("badge").isNull()).isTrue();
        }

        @Test
        @DisplayName("should send BROADCAST_ENDED only to the sender when the channel is offline")
        void rejectsOfflineSend() throws Exception {
            long channelId = newChannelId();
            SessionCapture sender = open(firstHandler, channelId, newMemberId());
            SessionCapture other = open(secondHandler, channelId, null);
            redis.delete("chat:live:" + channelId);

            send(firstHandler, sender.session(), "안녕");

            JsonNode error = takeMessage(sender);
            assertThat(List.of(error.path("type").asText(), error.path("code").asText(), error.path("message").asText()))
                    .containsExactly("ERROR", "BROADCAST_ENDED", "방송이 종료되었습니다");
            assertThat(other.received().poll(300, TimeUnit.MILLISECONDS)).isNull();
        }

        @Test
        @DisplayName("should keep the connection open when a send is rejected after the end hook")
        void rejectsAfterEndHookWithoutClosing() throws Exception {
            long ownerId = newMemberId();
            long channelId = newChannelIdFor(ownerId);
            SessionCapture sender = open(firstHandler, channelId, newMemberId());
            broadcastService.onAvailable("live/" + channelId);

            broadcastService.onUnavailable("live/" + channelId);
            send(firstHandler, sender.session(), "안녕");

            JsonNode error = takeMessage(sender);
            assertThat(error.path("code").asText()).isEqualTo("BROADCAST_ENDED");
            assertThat(sender.session().isOpen()).isTrue();
        }

        @Test
        @DisplayName("should publish on the same connection after the start hook follows an end hook")
        void resumesSameConnectionAfterRestart() throws Exception {
            long ownerId = newMemberId();
            long channelId = newChannelIdFor(ownerId);
            SessionCapture sender = open(firstHandler, channelId, newMemberId());
            broadcastService.onAvailable("live/" + channelId);
            broadcastService.onUnavailable("live/" + channelId);
            send(firstHandler, sender.session(), "종료 중");
            JsonNode error = takeMessage(sender);
            assertThat(error.path("code").asText()).isEqualTo("BROADCAST_ENDED");

            broadcastService.onAvailable("live/" + channelId);
            send(firstHandler, sender.session(), "다시 시작");

            assertThat(takeMessage(sender).get("text").asText()).isEqualTo("다시 시작");
            assertThat(sender.session().isOpen()).isTrue();
        }

        @Test
        @DisplayName("should publish a member message with the member nickname and null badge when connected clients are on both Spring instances")
        void publishesToBothSpringContexts() throws Exception {
            long channelId = newChannelId();
            long memberId = newMemberId();
            SessionCapture member = open(firstHandler, channelId, memberId);
            SessionCapture anonymous = open(secondHandler, channelId, null);

            send(firstHandler, member.session(), "안녕");

            JsonNode fromFirst = takeMessage(member);
            JsonNode fromSecond = takeMessage(anonymous);
            assertThat(List.of(fromFirst.get("type").asText(), fromSecond.get("type").asText()))
                    .containsExactly("CHAT", "CHAT");
            assertThat(List.of(fromFirst.get("nickname").asText(), fromSecond.get("nickname").asText()))
                    .containsExactly(nickname(memberId), nickname(memberId));
            assertThat(List.of(fromFirst.get("text").asText(), fromSecond.get("text").asText()))
                    .containsExactly("안녕", "안녕");
            assertThat(List.of(fromFirst.get("badge").isNull(), fromSecond.get("badge").isNull()))
                    .containsExactly(true, true);
        }

        @Test
        @DisplayName("should publish a message from the current session after another session is invalidated by password change")
        void rejectsOtherSessionAfterPasswordChange() throws Exception {
            String email = "chat" + UUID.randomUUID() + "@example.com";
            long memberId = memberService.signUp(new SignUpRequest(email, "abcd1234", "비번" + UUID.randomUUID().toString().substring(0, 6))).id();
            String sessionA = loginSessionId(email);
            String sessionB = loginSessionId(email);
            assertThat(sessionRepository.findByPrincipalName(String.valueOf(memberId)).keySet())
                    .contains(sessionA, sessionB);
            long channelId = newChannelId();
            SessionCapture current = open(firstHandler, channelId, memberId, sessionA);
            SessionCapture other = open(secondHandler, channelId, memberId, sessionB);

            memberService.changePassword(memberId, new ChangePasswordRequest("abcd1234", "abcd5678"), sessionA,
                    "127.0.0.1");
            assertThat(sessionRepository.findByPrincipalName(String.valueOf(memberId)).keySet())
                    .contains(sessionA).doesNotContain(sessionB);
            assertThat(sessionRepository.findById(sessionB)).isNull();
            send(secondHandler, other.session(), "거부될 메시지");
            assertThat(takeMessage(other).path("code").asText()).isEqualTo("LOGIN_REQUIRED");
            assertThat(other.received().poll(300, TimeUnit.MILLISECONDS)).isNull();

            send(firstHandler, current.session(), "전달될 메시지");
            assertThat(takeMessage(current).path("text").asText()).isEqualTo("전달될 메시지");
        }

        @Test
        @DisplayName("should reject a message with LOGIN_REQUIRED after the sending session is logged out")
        void rejectsLoggedOutSession() throws Exception {
            String email = "chat" + UUID.randomUUID() + "@example.com";
            long memberId = memberService.signUp(new SignUpRequest(email, "abcd1234", "로그아웃" + UUID.randomUUID().toString().substring(0, 6))).id();
            String sessionId = loginSessionId(email);
            logoutSession(sessionId);
            long channelId = newChannelId();
            SessionCapture sender = open(firstHandler, channelId, memberId, sessionId);

            send(firstHandler, sender.session(), "로그아웃 뒤 메시지");

            assertThat(takeMessage(sender).path("code").asText()).isEqualTo("LOGIN_REQUIRED");
        }

        @Test
        @DisplayName("should deliver the changed nickname on the next message through the same connection")
        void sendsChangedNicknameWithoutReconnect() throws Exception {
            long memberId = memberService.signUp(new SignUpRequest(
                    "chat" + UUID.randomUUID() + "@example.com", "abcd1234", "닉네임변경전" + UUID.randomUUID().toString().substring(0, 4))).id();
            long channelId = newChannelId();
            SessionCapture sender = open(firstHandler, channelId, memberId);
            String oldNickname = jdbcTemplate.queryForObject(
                    "SELECT nickname FROM member WHERE id = ?", String.class, memberId);
            redis.opsForValue().set("member:nickname:" + memberId, oldNickname);
            memberService.changeNickname(memberId, new ChangeNicknameRequest("닉네임변경후" + UUID.randomUUID().toString().substring(0, 4)));
            String changedNickname = jdbcTemplate.queryForObject(
                    "SELECT nickname FROM member WHERE id = ?", String.class, memberId);

            send(firstHandler, sender.session(), "이름 변경 뒤");

            assertThat(takeMessage(sender).path("nickname").asText()).isEqualTo(changedNickname);
        }

        @Test
        @DisplayName("should load and cache the database nickname when the nickname cache is missing")
        void loadsMissingNicknameCache() throws Exception {
            long channelId = newChannelId();
            long memberId = newMemberId();
            SessionCapture sender = open(firstHandler, channelId, memberId);
            redis.delete("member:nickname:" + memberId);
            String expectedNickname = nickname(memberId);

            send(firstHandler, sender.session(), "캐시 없는 닉네임");

            assertThat(takeMessage(sender).path("nickname").asText()).isEqualTo(expectedNickname);
            assertThat(redis.opsForValue().get("member:nickname:" + memberId)).isEqualTo(expectedNickname);
        }

        // DB에서 옛 닉네임을 읽은 뒤, 캐시에 쓰기 전에 변경이 끝나는 순서를 매번 만든다
        @Test
        @DisplayName("should keep the changed nickname in the cache when a chat read the old nickname before the change finished")
        void keepsChangedNicknameWhenChatReadTheOldOne() {
            long channelId = newChannelId();
            long memberId = newMemberId();
            String changedNickname = "변경" + UUID.randomUUID().toString().substring(0, 6);
            redis.opsForValue().set("chat:live:" + channelId, "1");
            redis.delete("member:nickname:" + memberId);
            MemberMapper readsBeforeChange = mock(MemberMapper.class);
            when(readsBeforeChange.findById(memberId)).thenAnswer(invocation -> {
                var beforeChange = memberMapper.findById(memberId);
                memberService.changeNickname(memberId, new ChangeNicknameRequest(changedNickname));
                return beforeChange;
            });
            ChatService service = new ChatService(readsBeforeChange, redis, objectMapper, sessionRepository,
                    restrictionMapper, settings, followMapper, bannedWords);

            assertThat(service.send(channelId, memberId, createActiveSession(), "변경 중 채팅", false))
                    .isEqualTo(ChatSendResult.SENT);

            assertThat(redis.opsForValue().get("member:nickname:" + memberId)).isEqualTo(changedNickname);
        }

        @Test
        @DisplayName("should expire the nickname cache when a chat fills it")
        void expiresNicknameFilledByChat() {
            long channelId = newChannelId();
            long memberId = newMemberId();
            redis.opsForValue().set("chat:live:" + channelId, "1");
            redis.delete("member:nickname:" + memberId);

            firstChatService.send(channelId, memberId, createActiveSession(), "캐시 채우기", false);

            assertThat(redis.getExpire("member:nickname:" + memberId)).isBetween(1L, 600L);
        }

        @Test
        @DisplayName("should expire the nickname cache when a nickname change overwrites it")
        void expiresNicknameWrittenByChange() {
            long memberId = newMemberId();

            memberService.changeNickname(memberId,
                    new ChangeNicknameRequest("만료" + UUID.randomUUID().toString().substring(0, 6)));

            assertThat(redis.getExpire("member:nickname:" + memberId)).isBetween(1L, 600L);
        }

        @Test
        @DisplayName("should deliver a message only to same-channel connections when a member sends it")
        void doesNotDeliverToOtherChannel() throws Exception {
            long channelId = newChannelId();
            SessionCapture sameChannel = open(firstHandler, channelId, null);
            SessionCapture otherChannel = open(secondHandler, newChannelId(), null);

            firstChatService.send(channelId, newMemberId(), "안녕");

            assertThat(takeMessage(sameChannel).get("text").asText()).isEqualTo("안녕");
            assertThat(otherChannel.received().poll(300, TimeUnit.MILLISECONDS)).isNull();
        }

        @Test
        @DisplayName("should publish a message with exactly 200 visible characters when the message is at the maximum length")
        void acceptsMaximumLengthMessage() throws Exception {
            long channelId = newChannelId();
            long memberId = newMemberId();
            SessionCapture sender = open(firstHandler, channelId, memberId);
            SessionCapture receiver = open(secondHandler, channelId, null);
            String text = "a".repeat(200);

            send(firstHandler, sender.session(), text);

            assertThat(takeMessage(receiver).get("text").asText()).isEqualTo(text);
        }

        @Test
        @DisplayName("should replace control characters with spaces and trim surrounding whitespace when a member sends a multiline message with padding")
        void normalizesMessageText() throws Exception {
            long channelId = newChannelId();
            SessionCapture sender = open(firstHandler, channelId, newMemberId());
            SessionCapture receiver = open(secondHandler, channelId, null);

            send(firstHandler, sender.session(), "  안\n녕  ");

            assertThat(takeMessage(receiver).get("text").asText()).isEqualTo(NORMALIZED_TEXT);
        }

        @Test
        @DisplayName("should send LOGIN_REQUIRED only to the sending connection when an anonymous connection sends a message")
        void rejectsAnonymousSend() throws Exception {
            long channelId = newChannelId();
            SessionCapture sender = open(firstHandler, channelId, null);
            SessionCapture other = open(secondHandler, channelId, null);

            send(firstHandler, sender.session(), "안녕");

            JsonNode error = takeMessage(sender);
            assertThat(List.of(error.get("type").asText(), error.get("code").asText()))
                    .containsExactly("ERROR", "LOGIN_REQUIRED");
            assertThat(other.received().poll(300, TimeUnit.MILLISECONDS)).isNull();
        }

        @Test
        @DisplayName("should send INVALID_MESSAGE only to the sending connection when the message contains only whitespace")
        void rejectsWhitespaceMessage() throws Exception {
            long channelId = newChannelId();
            SessionCapture sender = open(firstHandler, channelId, newMemberId());
            SessionCapture other = open(secondHandler, channelId, null);

            send(firstHandler, sender.session(), "   ");

            JsonNode error = takeMessage(sender);
            assertThat(List.of(error.get("type").asText(), error.get("code").asText()))
                    .containsExactly("ERROR", "INVALID_MESSAGE");
            assertThat(other.received().poll(300, TimeUnit.MILLISECONDS)).isNull();
        }

        @Test
        @DisplayName("should send INVALID_MESSAGE only to the sending connection when the message has 201 visible characters")
        void rejectsTooLongMessage() throws Exception {
            long channelId = newChannelId();
            SessionCapture sender = open(firstHandler, channelId, newMemberId());
            SessionCapture other = open(secondHandler, channelId, null);

            send(firstHandler, sender.session(), "a".repeat(201));

            JsonNode error = takeMessage(sender);
            assertThat(List.of(error.get("type").asText(), error.get("code").asText()))
                    .containsExactly("ERROR", "INVALID_MESSAGE");
            assertThat(other.received().poll(300, TimeUnit.MILLISECONDS)).isNull();
        }
    }

    @Nested
    @DisplayName("ChatWebSocketHandler.handleTextMessage")
    class HandleTextMessage {

        @Test
        @DisplayName("should deliver the first five messages sent within four seconds")
        void deliversFirstFiveMessages() throws Exception {
            long channelId = newChannelId();
            long memberId = newMemberId();
            SessionCapture sender = open(firstHandler, channelId, memberId);
            SessionCapture observer = open(firstHandler, channelId, null);
            redis.opsForValue().set("member:nickname:" + memberId, nickname(memberId));
            List<String> messages = List.of("하나", "둘", "셋", "넷", "다섯");

            long started = System.nanoTime();
            for (String message : messages) {
                send(firstHandler, sender.session(), message);
            }
            assertThat(Duration.ofNanos(System.nanoTime() - started)).isLessThanOrEqualTo(Duration.ofSeconds(4));

            List<String> delivered = new ArrayList<>();
            for (int i = 0; i < messages.size(); i++) {
                delivered.add(takeMessage(observer).path("text").asText());
            }
            assertThat(delivered).containsExactlyInAnyOrderElementsOf(messages);
        }

        @Test
        @DisplayName("should deliver exactly five of ten concurrent messages from the same member across two servers")
        void enforcesLimitAcrossServers() throws Exception {
            long channelId = newChannelId();
            SessionCapture observer = open(firstHandler, channelId, null);
            assertRateLimitActive(firstChatService, channelId);
            assertRateLimitActive(secondChatService, channelId);

            long memberId = newMemberId();
            List<SessionCapture> senders = new ArrayList<>();
            for (int i = 0; i < 5; i++) {
                senders.add(open(firstHandler, channelId, memberId));
                senders.add(open(secondHandler, channelId, memberId));
            }
            awaitSubscriberCount(channelId, 2);
            redis.opsForValue().set("member:nickname:" + memberId, nickname(memberId));

            CountDownLatch ready = new CountDownLatch(senders.size());
            CountDownLatch start = new CountDownLatch(1);
            List<String> messages = new ArrayList<>();
            try (ExecutorService executor = Executors.newFixedThreadPool(senders.size())) {
                List<Future<?>> tasks = new ArrayList<>();
                for (int i = 0; i < senders.size(); i++) {
                    SessionCapture sender = senders.get(i);
                    String message = "채팅 " + i;
                    messages.add(message);
                    tasks.add(executor.submit(() -> {
                        ready.countDown();
                        assertThat(start.await(5, TimeUnit.SECONDS)).isTrue();
                        send(sender.handler(), sender.session(), message);
                        return null;
                    }));
                }
                boolean allReady = ready.await(5, TimeUnit.SECONDS);
                start.countDown();
                assertThat(allReady).isTrue();
                for (var task : tasks) {
                    task.get(10, TimeUnit.SECONDS);
                }
            }

            List<String> delivered = new ArrayList<>();
            for (int i = 0; i < 5; i++) {
                JsonNode frame = takeMessage(observer);
                assertThat(frame.path("type").asText()).isEqualTo("CHAT");
                delivered.add(frame.path("text").asText());
            }
            assertThat(delivered).doesNotHaveDuplicates().allMatch(messages::contains);
            assertThat(observer.received().poll(300, TimeUnit.MILLISECONDS)).isNull();

            for (int i = 0; i < senders.size(); i++) {
                int expectedErrors = delivered.contains(messages.get(i)) ? 0 : 1;
                assertBatchFrames(senders.get(i), delivered, expectedErrors);
            }
        }

        private void assertBatchFrames(SessionCapture sender, List<String> expectedMessages, int expectedErrors)
                throws Exception {
            List<String> delivered = new ArrayList<>();
            List<JsonNode> errors = new ArrayList<>();
            for (int i = 0; i < expectedMessages.size() + expectedErrors; i++) {
                JsonNode frame = takeMessage(sender);
                if ("CHAT".equals(frame.path("type").asText())) {
                    delivered.add(frame.path("text").asText());
                } else {
                    errors.add(frame);
                }
            }
            assertThat(delivered).containsExactlyInAnyOrderElementsOf(expectedMessages);
            assertThat(errors).hasSize(expectedErrors).allSatisfy(this::assertRateLimitError);
            assertThat(sender.received().poll(300, TimeUnit.MILLISECONDS)).isNull();
        }

        private void assertRateLimitError(JsonNode frame) {
            assertThat(List.of(frame.path("type").asText(), frame.path("code").asText(), frame.path("message").asText()))
                    .containsExactly("ERROR", "RATE_LIMITED", "잠시 후 다시 보내 주세요");
        }
    }

    @Nested
    @DisplayName("ChatService.send")
    class MemberRateLimit {

        @Test
        @DisplayName("should deliver another member's message when one member has reached the rate limit")
        void allowsAnotherMember() throws Exception {
            long channelId = newChannelId();
            SessionCapture observer = open(firstHandler, channelId, null);
            assertRateLimitActive(firstChatService, channelId);

            assertThat(firstChatService.send(channelId, newMemberId(), createActiveSession(), "다른 회원", false))
                    .isEqualTo(ChatSendResult.SENT);
            assertThat(takeMessage(observer).path("text").asText()).isEqualTo("다른 회원");
        }

        @Test
        @DisplayName("should deliver at 5.1 seconds when the first message is at zero and the fifth is at four seconds")
        void allowsAfterOldestRecordLeavesWindow() throws Exception {
            long channelId = newChannelId();
            SessionCapture observer = open(firstHandler, channelId, null);
            long memberId = newMemberId();
            String sessionId = createActiveSession();
            redis.opsForValue().set("member:nickname:" + memberId, nickname(memberId));
            seedRecentMessages(memberId, 5100, 4100, 3100, 2100, 1100);

            assertThat(firstChatService.send(channelId, memberId, sessionId, "시간 경과", false))
                    .isEqualTo(ChatSendResult.SENT);
            assertThat(takeMessage(observer).path("text").asText()).isEqualTo("시간 경과");
            assertThat(redis.opsForZSet().range(rateKey(memberId), 0, -1)).hasSize(5).doesNotContain("prior-0");
        }

        @Test
        @DisplayName("should reject at 5.1 seconds when five messages were sent between 4.0 and 4.9 seconds")
        void rejectsWhileAllPreviousSendsAreWithinWindow() throws Exception {
            long channelId = newChannelId();
            open(firstHandler, channelId, null);
            long memberId = newMemberId();
            String sessionId = createActiveSession();
            redis.opsForValue().set("member:nickname:" + memberId, nickname(memberId));
            seedRecentMessages(memberId, 1100, 900, 700, 500, 200);

            assertThat(firstChatService.send(channelId, memberId, sessionId, "제한 중", false))
                    .isEqualTo(ChatSendResult.RATE_LIMITED);
        }

        @Test
        @DisplayName("should set a ten-second expiry for the member's rate key after an accepted send")
        void expiresAcceptedRateRecords() throws Exception {
            long channelId = newChannelId();
            open(firstHandler, channelId, null);
            long memberId = newMemberId();
            String sessionId = createActiveSession();
            redis.opsForValue().set("member:nickname:" + memberId, nickname(memberId));
            seedRecentMessages(memberId, 0);

            assertThat(firstChatService.send(channelId, memberId, sessionId, "만료 확인", false))
                    .isEqualTo(ChatSendResult.SENT);

            assertThat(redis.getExpire(rateKey(memberId), TimeUnit.MILLISECONDS)).isBetween(9500L, 10_000L);
        }

        @Test
        @DisplayName("should reject the sixth message after the same member sends three in one channel and two in another")
        void aggregatesChannelsByMember() throws Exception {
            long firstChannel = newChannelId();
            long secondChannel = newChannelId();
            open(firstHandler, firstChannel, null);
            open(firstHandler, secondChannel, null);
            assertRateLimitActive(firstChatService, firstChannel);

            for (long destination : List.of(firstChannel, secondChannel)) {
                long memberId = newMemberId();
                String sessionId = createActiveSession();
                redis.opsForValue().set("member:nickname:" + memberId, nickname(memberId));
                for (long channelId : List.of(firstChannel, firstChannel, firstChannel, secondChannel, secondChannel)) {
                    assertThat(firstChatService.send(channelId, memberId, sessionId, "허용된 채팅", false))
                            .isEqualTo(ChatSendResult.SENT);
                }

                assertThat(firstChatService.send(destination, memberId, sessionId, "채널 합산 제한", false))
                        .isEqualTo(ChatSendResult.RATE_LIMITED);
            }
        }

        @Test
        @DisplayName("should leave the accepted message count unchanged when a send is rate limited")
        void doesNotRecordOrDeliverRejectedMessage() throws Exception {
            long channelId = newChannelId();
            long memberId = newMemberId();
            SessionCapture sender = open(firstHandler, channelId, memberId);
            SessionCapture otherConnection = open(firstHandler, channelId, memberId);
            SessionCapture observer = open(firstHandler, channelId, null);
            redis.opsForValue().set("member:nickname:" + memberId, nickname(memberId));
            seedRecentMessages(memberId, 0, 0, 0, 0, 0);
            var accepted = redis.opsForZSet().rangeWithScores(rateKey(memberId), 0, -1);

            send(firstHandler, sender.session(), "제한된 채팅");

            JsonNode error = takeMessage(sender);
            assertThat(List.of(error.path("type").asText(), error.path("code").asText(), error.path("message").asText()))
                    .containsExactly("ERROR", "RATE_LIMITED", "잠시 후 다시 보내 주세요");
            assertThat(sender.received().poll(300, TimeUnit.MILLISECONDS)).isNull();
            assertThat(otherConnection.received().poll(300, TimeUnit.MILLISECONDS)).isNull();
            assertThat(observer.received().poll(300, TimeUnit.MILLISECONDS)).isNull();
            assertThat(redis.opsForZSet().rangeWithScores(rateKey(memberId), 0, -1)).hasSize(5).isEqualTo(accepted);
            assertThat(redis.getExpire(rateKey(memberId), TimeUnit.MILLISECONDS)).isBetween(1L, 7000L);
        }
    }

    @Nested
    @DisplayName("ChatWebSocketHandler.afterConnectionClosed")
    class ConnectionClosed {

        @Test
        @DisplayName("should retain the channel subscription and deliver a remote message when 50 connections repeatedly join and leave with one remaining")
        void retainsSubscriptionDuringConcurrentJoinAndLeave() throws Exception {
            long channelId = newChannelId();
            int workers = 50;
            CountDownLatch start = new CountDownLatch(1);
            ExecutorService executor = Executors.newFixedThreadPool(workers);
            List<java.util.concurrent.Future<?>> tasks = new ArrayList<>();
            for (int i = 0; i < workers; i++) {
                tasks.add(executor.submit(() -> {
                    start.await();
                    for (int cycle = 0; cycle < 5; cycle++) {
                        SessionCapture transientConnection = session(firstHandler, channelId, null);
                        firstHandler.afterConnectionEstablished(transientConnection.session());
                        firstHandler.afterConnectionClosed(transientConnection.session(), CloseStatus.NORMAL);
                    }
                    return null;
                }));
            }
            start.countDown();
            for (java.util.concurrent.Future<?> task : tasks) {
                task.get(30, TimeUnit.SECONDS);
            }
            executor.shutdown();
            SessionCapture remaining = open(firstHandler, channelId, null);

            secondChatService.send(channelId, newMemberId(), "마지막 연결");

            assertThat(takeMessage(remaining).get("text").asText()).isEqualTo("마지막 연결");
        }

        @Test
        @DisplayName("should unsubscribe from the channel when its last local connection closes")
        void unsubscribesOnLastConnection() throws Exception {
            long channelId = newChannelId();
            SessionCapture connection = open(firstHandler, channelId, null);
            awaitSubscriberCount(channelId, 1);

            firstHandler.afterConnectionClosed(connection.session(), CloseStatus.NORMAL);

            awaitSubscriberCount(channelId, 0);
        }
    }
}
