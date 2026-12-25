package com.livestream.broadcast;

import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.doThrow;
import static org.mockito.ArgumentMatchers.any;
import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.nullValue;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static org.mockito.AdditionalAnswers.delegatesTo;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.awaitility.Awaitility.await;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.livestream.TestcontainersConfiguration;
import com.livestream.UniqueSuffix;
import com.livestream.channel.StreamerApplicationReviewService;
import com.livestream.channel.StreamerApplicationService;
import com.livestream.channel.StudioTerms;
import com.livestream.channel.StudioTermsService;
import com.livestream.chat.ChatService;
import com.livestream.member.LoginMember;
import com.livestream.member.MemberService;
import com.livestream.member.Role;
import com.livestream.member.SignUpRequest;
import com.sun.net.httpserver.HttpServer;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.context.annotation.Import;
import org.springframework.data.redis.RedisSystemException;
import org.springframework.data.redis.connection.DataType;
import org.springframework.data.redis.core.RedisCallback;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.session.Session;
import org.springframework.session.SessionRepository;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

// 집계는 5초를 기다리지 않고 aggregate()를 직접 부른다(테스트 설정 app.scheduling.enabled=false).
// MediaMTX API는 테스트 설정의 주소(:19997)에 띄운 가짜다. 세션 목록을 페이지로 나눠 주고, 요청 수를 센다.
// Redis·Oracle은 Testcontainers. DB를 테스트끼리 같이 쓰므로 채널은 매번 새로 만들고, 판은 우리 방송 id로만 본다.
// "다음 회차"는 잠금 키를 지워 흉내 낸다. 잠금 만료 자체는 4초를 실제로 기다리는 테스트 하나가 본다
@SpringBootTest
@AutoConfigureMockMvc
@Import(TestcontainersConfiguration.class)
class ViewerCountIntegrationTest {

    private static final int FAKE_MEDIAMTX_PORT = 19997;
    private static final String SESSION_BYTES_KEY = "viewers:bytes";

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private MemberService memberService;

    @Autowired
    private StreamerApplicationService applicationService;

    @Autowired
    private StreamerApplicationReviewService reviewService;

    @Autowired
    private BroadcastService broadcastService;

    @Autowired
    private ViewerCounter viewerCounter;

    @Autowired
    private MediaMtxClient mediaMtxClient;

    @Autowired
    private BroadcastMapper broadcastMapper;

    @Autowired
    private ViewerSnapshot viewerSnapshot;

    @Autowired
    private StringRedisTemplate redis;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    private HttpServer fakeMediaMtx;
    private volatile List<List<SessionFixture>> sessionPages = List.of(List.of());
    @Autowired
    private StudioTermsService studioTerms;

    @Autowired
    private ChatService chatService;

    @Autowired
    private SessionRepository<? extends Session> sessionRepository;

    private volatile String pathsResponse = "{\"items\":[]}";
    private volatile boolean pathRequestFails;
    private final CountDownLatch stalledPathRequested = new CountDownLatch(1);
    private volatile CountDownLatch releaseStalledPath;
    private volatile boolean failing;
    private volatile Integer failingPage;
    private final AtomicInteger listRequests = new AtomicInteger();

    private record SessionFixture(String id, String path, String remoteAddr, long outboundBytes, String query) {
        SessionFixture(String id, String path, String remoteAddr, long outboundBytes) {
            this(id, path, remoteAddr, outboundBytes, "");
        }
    }

    private static String unique() {
        return UniqueSuffix.next();
    }

    @BeforeEach
    void startFakeMediaMtx() throws Exception {
        redis.delete(List.of(ViewerSnapshot.LOCK_KEY, ViewerSnapshot.CURRENT_KEY, SESSION_BYTES_KEY));
        fakeMediaMtx = HttpServer.create(new InetSocketAddress("localhost", FAKE_MEDIAMTX_PORT), 0);
        fakeMediaMtx.createContext("/v3/hlssessions/list", exchange -> {
            listRequests.incrementAndGet();
            String query = exchange.getRequestURI().getQuery();
            int page = query != null && query.matches(".*\\bpage=\\d+.*")
                    ? Integer.parseInt(query.replaceAll(".*\\bpage=(\\d+).*", "$1")) : 0;
            if (failing || Integer.valueOf(page).equals(failingPage)) {
                exchange.sendResponseHeaders(500, -1);
                exchange.close();
                return;
            }
            List<List<SessionFixture>> pages = sessionPages;
            List<SessionFixture> items = page < pages.size() ? pages.get(page) : List.of();
            int pageCount = pages.size() == 1 && pages.get(0).isEmpty() ? 0 : pages.size();
            List<String> json = new ArrayList<>();
            for (SessionFixture item : items) {
                json.add("{\"id\":\"" + item.id() + "\",\"created\":\"2026-11-27T22:05:39Z\","
                        + "\"remoteAddr\":\"" + item.remoteAddr() + "\",\"path\":\"" + item.path() + "\",\"query\":\"" + item.query() + "\","
                        + "\"user\":\"\",\"expiresAt\":null,\"userAgent\":\"test\",\"isCDN\":false,\"outboundBytes\":"
                        + item.outboundBytes() + "}");
            }
            byte[] body = ("{\"itemCount\":" + items.size() + ",\"pageCount\":" + pageCount + ",\"items\":["
                    + String.join(",", json) + "]}").getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        fakeMediaMtx.createContext("/v3/paths/list", exchange -> {
            CountDownLatch stalled = releaseStalledPath;
            if (stalled != null) {
                stalledPathRequested.countDown();
                waitForSignal(stalled);
            }
            if (pathRequestFails || stalled != null) {
                exchange.sendResponseHeaders(500, -1);
            } else {
                byte[] body = pathsResponse.getBytes(StandardCharsets.UTF_8);
                exchange.getResponseHeaders().add("Content-Type", "application/json");
                exchange.sendResponseHeaders(200, body.length);
                exchange.getResponseBody().write(body);
            }
            exchange.close();
        });
        fakeMediaMtx.start();
    }

    @AfterEach
    void stopFakeMediaMtx() {
        fakeMediaMtx.stop(0);
    }

    // 가입 → 신청 → 승인. 채널 id를 돌려준다
    private long newChannel() {
        long memberId = memberService.signUp(
                new SignUpRequest("v" + unique() + "@example.com", "abcd1234", "시청" + unique())).id();
        applicationService.apply(memberId, Role.MEMBER);
        long applicationId = jdbcTemplate.queryForObject(
                "SELECT id FROM streamer_application WHERE member_id = ? AND status = 'PENDING'", Long.class, memberId);
        reviewService.approve(applicationId);
        return jdbcTemplate.queryForObject("SELECT id FROM channel WHERE member_id = ?", Long.class, memberId);
    }

    // 방송을 시작하고 그 방송 id를 돌려준다
    private long goLive(long channelId) {
        broadcastService.onAvailable("live/" + channelId);
        return jdbcTemplate.queryForObject(
                "SELECT id FROM broadcast WHERE channel_id = ? AND ended_at IS NULL", Long.class, channelId);
    }

    private static List<SessionFixture> sessions(long channelId, int count) {
        return sessionsFrom("172.18.0.9", channelId, count);
    }

    // 같은 IP에서 연 세션 count개. 탭마다 포트가 다르다
    private static List<SessionFixture> sessionsFrom(String ip, long channelId, int count) {
        List<SessionFixture> sessions = new ArrayList<>();
        for (int i = 0; i < count; i++) {
            sessions.add(new SessionFixture(UUID.randomUUID().toString(), "live/" + channelId,
                    ip + ":" + (40000 + i), 1L));
        }
        return sessions;
    }

    private static SessionFixture session(String id, long channelId, long outboundBytes) {
        return new SessionFixture(id, "live/" + channelId, "203.0.113.7:41000", outboundBytes);
    }

    private static List<SessionFixture> concat(List<SessionFixture> a, List<SessionFixture> b) {
        List<SessionFixture> all = new ArrayList<>(a);
        all.addAll(b);
        return all;
    }

    // 다음 회차: 이번 회차 잠금이 풀린 것처럼 한다
    private void nextRound() {
        redis.delete(ViewerSnapshot.LOCK_KEY);
    }

    private String currentCountKey() {
        return "viewers:" + redis.opsForValue().get(ViewerSnapshot.CURRENT_KEY) + ":count";
    }

    // 지금 판(방송ID → 수)
    private Map<Object, Object> currentSnapshot() {
        return redis.opsForHash().entries(currentCountKey());
    }

    private long viewerCountOf(long channelId) throws Exception {
        String body = mockMvc.perform(get("/api/channels/" + channelId)).andReturn().getResponse()
                .getContentAsString();
        return objectMapper.readTree(body).get("viewerCount").asLong();
    }

    private record PublishedRound(String id, long count, Map<Object, Object> bytes) {
    }

    private PublishedRound publishedRound(long broadcastId) {
        return new PublishedRound(redis.opsForValue().get(ViewerSnapshot.CURRENT_KEY),
                viewerSnapshot.viewerCount(broadcastId), redis.opsForHash().entries(SESSION_BYTES_KEY));
    }

    private List<Long> publishedCounts(long channelId, List<ViewerCounter> roundCounters) throws Exception {
        List<List<SessionFixture>> rounds = List.of(
                List.of(session("s1", channelId, 1000L), session("s2", channelId, 2000L)),
                List.of(session("s1", channelId, 1001L), session("s2", channelId, 2000L)),
                List.of(session("s1", channelId, 1001L), session("s2", channelId, 2000L)));
        List<Long> counts = new ArrayList<>();
        for (int i = 0; i < roundCounters.size(); i++) {
            nextRound();
            sessionPages = List.of(rounds.get(i));
            roundCounters.get(i).aggregate();
            counts.add(viewerCountOf(channelId));
        }
        return counts;
    }

    private void publishStatsRound(long channelId, int count) {
        nextRound();
        List<SessionFixture> all = concat(sessions(channelId, Math.min(count, 5)),
                sessionsFrom("172.18.0.10", channelId, Math.max(count - 5, 0)));
        sessionPages = List.of(all);
        viewerCounter.aggregate();
    }

    private Map<String, String> studioMetrics(long broadcastId) {
        return redis.<String, String>opsForHash().entries("broadcast:stats:" + broadcastId);
    }

    private void samplePath(long channelId, int width, int height, long inboundBytes) {
        pathsResponse = """
                {"pageCount":1,"items":[{"name":"live/%d","available":true,"inboundBytes":%d,
                    "tracks2":[{"codec":"MPEG-4 Audio","codecProps":{}},
                               {"codec":"H264","codecProps":{"width":%d,"height":%d}}]}]}
                """.formatted(channelId, inboundBytes, width, height);
    }

    private ResultActions stats(long channelId, long requestedChannel) throws Exception {
        long memberId = ownerId(channelId);
        studioTerms.agree(memberId, List.of(StudioTerms.values()));
        LoginMember principal = new LoginMember(memberId, Role.STREAMER);
        var token = UsernamePasswordAuthenticationToken.authenticated(
                principal, null, List.of(new SimpleGrantedAuthority("ROLE_STREAMER")));
        return mockMvc.perform(get("/api/studio/broadcast/stats").param("channelId", String.valueOf(requestedChannel))
                .with(authentication(token)));
    }

    private static void waitForSignal(CountDownLatch signal) {
        try {
            assertThat(signal.await(8, TimeUnit.SECONDS)).isTrue();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new AssertionError("Interrupted while waiting for test signal", e);
        }
    }

    private long ownerId(long channelId) {
        return jdbcTemplate.queryForObject("SELECT member_id FROM channel WHERE id = ?", Long.class, channelId);
    }

    private static <S extends Session> String createSession(SessionRepository<S> repository) {
        S session = repository.createSession();
        repository.save(session);
        return session.getId();
    }

    private void startedAt(long broadcastId, String startedAt) {
        jdbcTemplate.update("UPDATE broadcast SET started_at = TO_TIMESTAMP(?, 'YYYY-MM-DD HH24:MI:SS') WHERE id = ?",
                startedAt, broadcastId);
    }

    @Nested
    @DisplayName("GET /api/studio/broadcast/stats")
    class StudioStats {

        @Test
        @DisplayName("should return two distinct chat participants after four accepted messages and zero on the next broadcast")
        void reportsParticipantsForEachBroadcast() throws Exception {
            long channelId = newChannel();
            long streamerId = ownerId(channelId);
            long viewerId = ownerId(newChannel());
            String streamerSession = createSession(sessionRepository);
            goLive(channelId);
            for (int i = 0; i < 3; i++) {
                assertThat(String.valueOf(chatService.send(channelId, streamerId, streamerSession, "방송 채팅 " + i, true)))
                        .isEqualTo("SENT");
            }
            String viewerSession = createSession(sessionRepository);
            assertThat(String.valueOf(chatService.send(channelId, viewerId, viewerSession, "시청자 채팅", false)))
                    .isEqualTo("SENT");

            stats(channelId, channelId).andExpect(status().isOk()).andExpect(jsonPath("$.chatParticipants").value(2));

            broadcastService.onUnavailable("live/" + channelId);
            goLive(channelId);

            stats(channelId, channelId).andExpect(status().isOk()).andExpect(jsonPath("$.chatParticipants").value(0));
        }

        @Test
        @DisplayName("should return the start time of my active broadcast")
        void returnsStartTime() throws Exception {
            long channelId = newChannel();
            startedAt(goLive(channelId), "2026-11-12 05:00:00");

            stats(channelId, channelId).andExpect(status().isOk())
                    .andExpect(jsonPath("$.startedAt").value("2026-11-12T05:00:00Z"));
        }

        @Test
        @DisplayName("should return JSON null when my channel is offline")
        void returnsJsonNull() throws Exception {
            long channelId = newChannel();
            goLive(channelId);
            broadcastService.onUnavailable("live/" + channelId);

            stats(channelId, channelId).andExpect(status().isOk()).andExpect(content().string("null"));
        }

        @Test
        @DisplayName("should read only the signed-in streamer's broadcast even when another channel is specified")
        void ignoresOtherChannel() throws Exception {
            long own = newChannel();
            long other = newChannel();
            startedAt(goLive(own), "2026-11-12 05:00:00");
            startedAt(goLive(other), "2026-11-12 06:00:00");

            stats(own, other).andExpect(status().isOk())
                    .andExpect(jsonPath("$.startedAt").value("2026-11-12T05:00:00Z"));
        }
    }

    @Nested
    @DisplayName("aggregate and write broadcast stats")
    class StudioAggregation {

        @Test
        @DisplayName("should expose the resolution from the incoming video track")
        void exposesResolution() throws Exception {
            long channelId = newChannel();
            goLive(channelId);
            samplePath(channelId, 1280, 720, 1000);
            publishStatsRound(channelId, 0);

            stats(channelId, channelId).andExpect(jsonPath("$.width").value(1280))
                    .andExpect(jsonPath("$.height").value(720));
        }

        @Test
        @DisplayName("should report 2000 kbps when inbound bytes rise by 750000 in three seconds")
        void reportsBitrate() throws Exception {
            long channelId = newChannel();
            long broadcastId = goLive(channelId);
            LiveBroadcast broadcast = broadcastMapper.findLiveBroadcasts().stream()
                    .filter(row -> row.id() == broadcastId).findFirst().orElseThrow();
            writeStudioRound(broadcast, 0L, new ViewerSnapshot.PathSample(1280, 720, 1000, 100_000L));
            writeStudioRound(broadcast, 0L, new ViewerSnapshot.PathSample(1280, 720, 751_000, 103_000L));

            stats(channelId, channelId).andExpect(jsonPath("$.bitrateKbps").value(2000));
        }

        @Test
        @DisplayName("should leave bitrate absent when there is no previous inbound byte sample")
        void firstSampleHasNoBitrate() throws Exception {
            long channelId = newChannel();
            goLive(channelId);
            samplePath(channelId, 1280, 720, 1000);
            publishStatsRound(channelId, 0);

            stats(channelId, channelId).andExpect(jsonPath("$.width").value(1280))
                    .andExpect(jsonPath("$.bitrateKbps").value(nullValue()));
        }

        @Test
        @DisplayName("should report current peak and average from three published rounds")
        void aggregatesCounts() throws Exception {
            long channelId = newChannel();
            goLive(channelId);
            for (int count : List.of(3, 7, 5)) {
                publishStatsRound(channelId, count);
            }

            stats(channelId, channelId).andExpect(jsonPath("$.viewers").value(5))
                    .andExpect(jsonPath("$.peakViewers").value(7)).andExpect(jsonPath("$.averageViewers").value(5));
        }

        @Test
        @DisplayName("should include a zero-viewer round and round the average to the nearest integer")
        void includesZeroAndRounds() throws Exception {
            long channelId = newChannel();
            goLive(channelId);
            publishStatsRound(channelId, 0);
            publishStatsRound(channelId, 3);

            stats(channelId, channelId).andExpect(jsonPath("$.averageViewers").value(2));
        }

        @Test
        @DisplayName("should publish new viewer counts and retain the last media values when the path request fails")
        void retainsMediaOnFailure() throws Exception {
            long channelId = newChannel();
            long broadcastId = goLive(channelId);
            LiveBroadcast broadcast = broadcastMapper.findLiveBroadcasts().stream()
                    .filter(row -> row.id() == broadcastId).findFirst().orElseThrow();
            writeStudioRound(broadcast, 2L, new ViewerSnapshot.PathSample(1280, 720, 1000, 100_000L));
            writeStudioRound(broadcast, 2L, new ViewerSnapshot.PathSample(1280, 720, 751_000, 103_000L));
            pathRequestFails = true;
            publishStatsRound(channelId, 3);

            stats(channelId, channelId).andExpect(jsonPath("$.viewers").value(3))
                    .andExpect(jsonPath("$.width").value(1280)).andExpect(jsonPath("$.height").value(720))
                    .andExpect(jsonPath("$.bitrateKbps").value(2000));
        }

        @Test
        @DisplayName("should exclude the rejected round from peak and average when it loses the lock")
        void excludesLostLock() throws Exception {
            long channelId = newChannel();
            long broadcastId = goLive(channelId);
            LiveBroadcast broadcast = broadcastMapper.findLiveBroadcasts().stream()
                    .filter(row -> row.id() == broadcastId).findFirst().orElseThrow();
            writeStudioRound(broadcast, 2L, null);
            nextRound();
            assertThat(viewerSnapshot.tryLock("expired-owner")).isTrue();
            nextRound();
            assertThat(viewerSnapshot.tryLock("current-owner")).isTrue();
            assertThat(viewerSnapshot.write("expired-owner", List.of(broadcast), Map.of(broadcast.id(), 50L),
                    Map.of(), Map.of())).isFalse();
            assertThat(viewerSnapshot.write("current-owner", List.of(broadcast), Map.of(broadcast.id(), 4L),
                    Map.of(), Map.of())).isTrue();

            assertThat(studioMetrics(broadcastId)).containsEntry("samples", "2").containsEntry("sum", "6");
            stats(channelId, channelId).andExpect(jsonPath("$.peakViewers").value(4))
                    .andExpect(jsonPath("$.averageViewers").value(3));
        }

        @Test
        @DisplayName("should return current and peak viewers from the same published round when a latch publishes a higher count after the first Redis read")
        void readsOnePublishedRound() throws Exception {
            long channelId = newChannel();
            long broadcastId = goLive(channelId);
            LiveBroadcast broadcast = broadcastMapper.findLiveBroadcasts().stream()
                    .filter(row -> row.id() == broadcastId).findFirst().orElseThrow();
            writeStudioRound(broadcast, 3L, null);
            CountDownLatch firstRead = new CountDownLatch(1);
            CountDownLatch finishRead = new CountDownLatch(1);
            AtomicBoolean firstCommand = new AtomicBoolean(true);
            StringRedisTemplate delayedRead = new StringRedisTemplate(redis.getRequiredConnectionFactory()) {
                @Override
                public <T> T execute(RedisCallback<T> action, boolean exposeConnection, boolean pipeline) {
                    T result = super.execute(action, exposeConnection, pipeline);
                    if (firstCommand.compareAndSet(true, false)) {
                        firstRead.countDown();
                        waitForSignal(finishRead);
                    }
                    return result;
                }
            };

            try (ExecutorService executor = Executors.newSingleThreadExecutor()) {
                Future<ViewerSnapshot.Stats> pending = executor.submit(() -> new ViewerSnapshot(delayedRead).readStats(broadcast));
                try {
                    waitForSignal(firstRead);
                    writeStudioRound(broadcast, 7L, null);
                    assertThat(viewerSnapshot.viewerCount(broadcastId)).isEqualTo(7);
                } finally {
                    finishRead.countDown();
                }

                ViewerSnapshot.Stats stats = pending.get(5, TimeUnit.SECONDS);
                System.out.printf("Reader overlap: current=%d peak=%d%n", stats.viewers(), stats.peakViewers());
                assertThat(stats.viewers()).isEqualTo(3L);
                assertThat(stats.peakViewers()).isEqualTo(3L);
            }
        }

        @Test
        @DisplayName("should publish fresh viewer counts before the lease expires when the path endpoint stalls beyond the lease and HLS sessions return immediately")
        void publishesWhenPathEndpointStalls() throws Exception {
            long channelId = newChannel();
            long broadcastId = goLive(channelId);
            LiveBroadcast broadcast = broadcastMapper.findLiveBroadcasts().stream()
                    .filter(row -> row.id() == broadcastId).findFirst().orElseThrow();
            writeStudioRound(broadcast, 2L, new ViewerSnapshot.PathSample(1280, 720, 1000, 100_000L));
            nextRound();
            sessionPages = List.of(sessions(channelId, 3));
            CountDownLatch stalled = new CountDownLatch(1);
            releaseStalledPath = stalled;

            try (ExecutorService executor = Executors.newSingleThreadExecutor()) {
                Future<?> pending = executor.submit(viewerCounter::aggregate);
                try {
                    waitForSignal(stalledPathRequested);
                    assertThat(redis.getExpire(ViewerSnapshot.LOCK_KEY, TimeUnit.MILLISECONDS)).isPositive();
                    pending.get(5, TimeUnit.SECONDS);
                    assertThat(stalled.getCount()).isEqualTo(1);
                    long current = viewerSnapshot.viewerCount(broadcastId);
                    System.out.printf("Unanswered path request: previous=2 current=%d%n", current);
                    assertThat(current).isEqualTo(3L);
                    assertThat(studioMetrics(broadcastId)).containsEntry("width", "1280").containsEntry("height", "720");
                } finally {
                    stalled.countDown();
                }
            }
        }

        private void writeStudioRound(LiveBroadcast broadcast, long count, ViewerSnapshot.PathSample media) {
            nextRound();
            assertThat(viewerSnapshot.tryLock("studio-round")).isTrue();
            assertThat(viewerSnapshot.write("studio-round", List.of(broadcast), Map.of(broadcast.id(), count),
                    Map.of(), media == null ? Map.of() : Map.of(broadcast.channelId(), media))).isTrue();
        }
    }

    @Nested
    @DisplayName("overlapping broadcast lifecycle hooks")
    class StudioChatLifecycle {

        @Test
        @DisplayName("should retain any accepted chat participant when a latch pauses the first start before Redis initialization and a duplicate start arrives")
        void duplicateStartPreservesParticipant() throws Exception {
            long channelId = newChannel();
            String path = "live/" + channelId;
            CountDownLatch committed = new CountDownLatch(1);
            CountDownLatch finishStart = new CountDownLatch(1);
            BroadcastMapper delayedMapper = mock(BroadcastMapper.class, delegatesTo(broadcastMapper));
            doAnswer(call -> {
                broadcastMapper.insertLive(channelId);
                committed.countDown();
                waitForSignal(finishStart);
                return null;
            }).when(delayedMapper).insertLive(channelId);
            BroadcastService delayedStart = new BroadcastService(delayedMapper, mediaMtxClient, redis);

            try (ExecutorService executor = Executors.newSingleThreadExecutor()) {
                Future<?> pending = executor.submit(() -> delayedStart.onAvailable(path));
                try {
                    waitForSignal(committed);
                    assertThat(broadcastMapper.findLiveChannelIds()).contains(channelId);
                    broadcastService.onAvailable(path);
                    sendAcceptedChat(channelId);
                    assertThat(chatService.participantCount(channelId)).isEqualTo(1);
                } finally {
                    finishStart.countDown();
                }
                pending.get(5, TimeUnit.SECONDS);
                long retained = chatService.participantCount(channelId);
                System.out.printf("Duplicate start: accepted participants=1 retained=%d%n", retained);
                assertThat(retained).isEqualTo(1);
            }
        }

        @Test
        @DisplayName("should preserve the next broadcast chat state and participants when a latch delays the previous broadcast cleanup until after a new message is accepted")
        void delayedEndPreservesNewBroadcast() throws Exception {
            long channelId = newChannel();
            String path = "live/" + channelId;
            long firstBroadcast = goLive(channelId);
            CountDownLatch committed = new CountDownLatch(1);
            CountDownLatch finishEnd = new CountDownLatch(1);
            var delegate = delegatesTo(broadcastMapper);
            BroadcastMapper delayedMapper = mock(BroadcastMapper.class, delegate);
            doAnswer(call -> {
                Object result = delegate.answer(call);
                committed.countDown();
                waitForSignal(finishEnd);
                return result;
            }).when(delayedMapper).endLive(org.mockito.ArgumentMatchers.eq(firstBroadcast),
                    org.mockito.ArgumentMatchers.any(BroadcastMapper.EndMetrics.class));
            BroadcastService delayedEnd = new BroadcastService(delayedMapper, mediaMtxClient, redis);

            try (ExecutorService executor = Executors.newSingleThreadExecutor()) {
                Future<?> pending = executor.submit(() -> delayedEnd.onUnavailable(path));
                try {
                    waitForSignal(committed);
                    assertThat(broadcastMapper.findLiveChannelIds()).doesNotContain(channelId);
                    assertThat(goLive(channelId)).isNotEqualTo(firstBroadcast);
                    sendAcceptedChat(channelId);
                    assertThat(chatService.participantCount(channelId)).isEqualTo(1);
                } finally {
                    finishEnd.countDown();
                }
                pending.get(5, TimeUnit.SECONDS);
                long retained = chatService.participantCount(channelId);
                boolean live = Boolean.TRUE.equals(redis.hasKey("chat:live:" + channelId));
                System.out.printf("Delayed stop: accepted participants=1 retained=%d chatLive=%b%n", retained, live);
                assertThat(retained).isEqualTo(1);
                assertThat(live).isTrue();
            }
        }

        private void sendAcceptedChat(long channelId) {
            String session = createSession(sessionRepository);
            assertThat(String.valueOf(chatService.send(channelId, ownerId(channelId), session, "방송 채팅", true)))
                    .isEqualTo("SENT");
        }
    }

    @Nested
    @DisplayName("ViewerCountIntegration")
    class Integration {

        @Test
        @DisplayName("should store A=3 and B=1 by broadcast id without C in the current snapshot when live A, live B and offline C have 3, 1 and 2 sessions")
        void storesLiveCountsByBroadcastId() {
            long a = newChannel();
            long b = newChannel();
            long c = newChannel();
            long broadcastA = goLive(a);
            long broadcastB = goLive(b);
            // C는 방송했다가 끝났다. 끝난 방송은 판에 없어야 한다
            long endedC = goLive(c);
            broadcastService.onUnavailable("live/" + c);
            sessionPages = List.of(concat(concat(sessions(a, 3), sessions(b, 1)), sessions(c, 2)));

            viewerCounter.aggregate();

            assertThat(currentSnapshot()).containsEntry(String.valueOf(broadcastA), "3")
                    .containsEntry(String.valueOf(broadcastB), "1")
                    .doesNotContainKey(String.valueOf(endedC));
        }

        @Test
        @DisplayName("should return viewerCount 3 from the channel lookup of A after aggregating 3 sessions on A")
        void returnsViewerCountFromChannelLookup() throws Exception {
            long a = newChannel();
            goLive(a);
            sessionPages = List.of(sessions(a, 3));

            viewerCounter.aggregate();

            assertThat(viewerCountOf(a)).isEqualTo(3);
        }

        @Test
        @DisplayName("should return viewerCount 0 from the channel lookup of a channel that is not live even when its path has sessions")
        void returnsZeroForOfflineChannel() throws Exception {
            long offline = newChannel();
            sessionPages = List.of(sessions(offline, 2));

            viewerCounter.aggregate();

            assertThat(viewerCountOf(offline)).isZero();
        }

        @Test
        @DisplayName("should write a new snapshot in the next round after a round in which MediaMTX failed")
        void recoversAfterFailedRound() throws Exception {
            long a = newChannel();
            goLive(a);
            sessionPages = List.of(sessions(a, 3));
            viewerCounter.aggregate();
            nextRound();
            failing = true;
            viewerCounter.aggregate();
            nextRound();
            failing = false;
            sessionPages = List.of(sessions(a, 1));

            viewerCounter.aggregate();

            assertThat(viewerCountOf(a)).isEqualTo(1);
        }

        @Test
        @DisplayName("should store 0 for live channel D with no session in the current snapshot")
        void storesZeroForLiveChannelWithoutSessions() {
            long d = newChannel();
            long broadcastD = goLive(d);
            sessionPages = List.of(List.of());

            viewerCounter.aggregate();

            assertThat(currentSnapshot()).containsEntry(String.valueOf(broadcastD), "0");
        }

        @Test
        @DisplayName("should count the sessions from both pages when MediaMTX returns the session list in 2 pages")
        void countsSessionsFromEveryPage() throws Exception {
            long a = newChannel();
            goLive(a);
            sessionPages = List.of(sessions(a, 2), sessions(a, 1));

            viewerCounter.aggregate();

            assertThat(viewerCountOf(a)).isEqualTo(3);
        }

        @Test
        @DisplayName("should read the MediaMTX session list once when two counters aggregate at the same time")
        void readsSessionListOnceForTwoServers() throws Exception {
            long a = newChannel();
            goLive(a);
            sessionPages = List.of(sessions(a, 1));
            // 서버 2대: 같은 Redis·DB·MediaMTX를 보는 집계 객체 두 개
            ViewerCounter otherServer = new ViewerCounter(mediaMtxClient, broadcastMapper, viewerSnapshot, 5);
            CountDownLatch start = new CountDownLatch(1);
            ExecutorService pool = Executors.newFixedThreadPool(2);
            try {
                List<Future<?>> rounds = new ArrayList<>();
                for (ViewerCounter counter : List.of(viewerCounter, otherServer)) {
                    rounds.add(pool.submit(() -> {
                        start.await();
                        counter.aggregate();
                        return null;
                    }));
                }
                start.countDown();
                for (Future<?> round : rounds) {
                    round.get(10, TimeUnit.SECONDS);
                }
            } finally {
                pool.shutdownNow();
            }

            assertThat(listRequests.get()).isEqualTo(1);
        }

        @Test
        @DisplayName("should not read the session list again when a second counter runs before the lock expires")
        void skipsSecondCounterBeforeLockExpires() {
            long a = newChannel();
            goLive(a);
            sessionPages = List.of(sessions(a, 1));
            ViewerCounter otherServer = new ViewerCounter(mediaMtxClient, broadcastMapper, viewerSnapshot, 5);
            viewerCounter.aggregate();

            otherServer.aggregate();

            assertThat(listRequests.get()).isEqualTo(1);
        }

        @Test
        @DisplayName("should hold the round lock for at most 2 seconds")
        void holdsLockForTwoSeconds() {
            sessionPages = List.of(List.of());

            viewerCounter.aggregate();

            assertThat(redis.getExpire(ViewerSnapshot.LOCK_KEY, TimeUnit.MILLISECONDS)).isBetween(1L, 2000L);
        }

        @Test
        @DisplayName("should let the other counter aggregate in the next round after the lock of the stopped counter expires")
        void otherCounterTakesOverAfterLockExpires() {
            long a = newChannel();
            goLive(a);
            sessionPages = List.of(sessions(a, 1));
            ViewerCounter otherServer = new ViewerCounter(mediaMtxClient, broadcastMapper, viewerSnapshot, 5);
            // 이 서버가 한 회차를 센 뒤 멈췄다. 잠금은 지우지 않고 만료를 기다린다
            viewerCounter.aggregate();
            await().atMost(Duration.ofSeconds(6)).pollInterval(Duration.ofMillis(100))
                    .until(() -> !redis.hasKey(ViewerSnapshot.LOCK_KEY));

            otherServer.aggregate();

            assertThat(listRequests.get()).isEqualTo(2);
        }

        @Test
        @DisplayName("should make the snapshot expire 2 minutes after it is written")
        void expiresSnapshotAfterTwoMinutes() {
            long a = newChannel();
            goLive(a);
            sessionPages = List.of(sessions(a, 1));

            viewerCounter.aggregate();

            assertThat(redis.getExpire(currentCountKey(), TimeUnit.SECONDS)).isBetween(110L, 120L);
        }

        @Test
        @DisplayName("should return viewerCount 0 for a live channel when the current snapshot has expired")
        void returnsZeroWhenSnapshotExpired() throws Exception {
            long a = newChannel();
            goLive(a);
            sessionPages = List.of(sessions(a, 3));
            viewerCounter.aggregate();
            // 2분이 지난 것처럼 판을 바로 만료시킨다. 새 판은 만들지 않는다(집계가 멈춤)
            String countKey = currentCountKey();
            redis.expire(countKey, Duration.ofMillis(1));
            await().atMost(Duration.ofSeconds(2)).until(() -> !redis.hasKey(countKey));

            assertThat(viewerCountOf(a)).isZero();
        }

        @Test
        @DisplayName("should return viewerCount 0 for a live channel when no snapshot has been made")
        void returnsZeroWithoutSnapshot() throws Exception {
            long a = newChannel();
            goLive(a);

            assertThat(viewerCountOf(a)).isZero();
        }

        @Test
        @DisplayName("should keep viewerCount of the previous snapshot when MediaMTX fails in the next round")
        void keepsPreviousSnapshotWhenMediaMtxFails() throws Exception {
            long a = newChannel();
            goLive(a);
            sessionPages = List.of(sessions(a, 3));
            viewerCounter.aggregate();
            nextRound();
            failing = true;

            viewerCounter.aggregate();

            assertThat(viewerCountOf(a)).isEqualTo(3);
        }

        @Test
        @DisplayName("should publish the same round counts when two counters alternate over the same history as one counter")
        void sharesHistoryAcrossAlternatingCounters() throws Exception {
            long channelId = newChannel();
            goLive(channelId);
            ViewerCounter otherServer = new ViewerCounter(mediaMtxClient, broadcastMapper, new ViewerSnapshot(redis), 5);
            List<Long> single = publishedCounts(channelId, List.of(viewerCounter, viewerCounter, viewerCounter));
            redis.delete(SESSION_BYTES_KEY);

            List<Long> alternating = publishedCounts(channelId, List.of(viewerCounter, otherServer, viewerCounter));

            assertThat(List.of(single, alternating)).containsExactly(List.of(2L, 1L, 0L), List.of(2L, 1L, 0L));
        }

        @Test
        @DisplayName("should replace session history with all current session ids and byte totals including uncounted sessions")
        void replacesHistoryWithAllCurrentSessions() {
            long channelId = newChannel();
            goLive(channelId);
            sessionPages = List.of(List.of(session("s1", channelId, 1000L), session("gone", channelId, 2000L)));
            viewerCounter.aggregate();
            nextRound();
            SessionFixture otherPath = new SessionFixture("other", "other/path", "198.51.100.4:41000", 3000L);
            sessionPages = List.of(List.of(session("s1", channelId, 1000L), otherPath));

            viewerCounter.aggregate();

            assertThat(redis.opsForHash().entries(SESSION_BYTES_KEY))
                    .containsExactlyInAnyOrderEntriesOf(Map.of("s1", "1000", "other", "3000"));
        }

        @Test
        @DisplayName("should count all first-seen sessions even at zero bytes when session history is missing")
        void countsFirstSeenSessionsAtZeroWithoutHistory() throws Exception {
            long channelId = newChannel();
            goLive(channelId);
            sessionPages = List.of(List.of(session("s1", channelId, 0L), session("s2", channelId, 0L)));

            viewerCounter.aggregate();

            assertThat(viewerCountOf(channelId)).isEqualTo(2L);
        }

        @Test
        @DisplayName("should remove session history when the MediaMTX session list is empty")
        void dropsHistoryWhenSessionListIsEmpty() {
            long channelId = newChannel();
            goLive(channelId);
            sessionPages = List.of(List.of(session("s1", channelId, 1000L)));
            viewerCounter.aggregate();
            assertThat(redis.hasKey(SESSION_BYTES_KEY)).isTrue();
            nextRound();
            sessionPages = List.of(List.of());

            viewerCounter.aggregate();

            assertThat(redis.hasKey(SESSION_BYTES_KEY)).isFalse();
        }

        @Test
        @DisplayName("should renew the two-minute session history expiry when replacing the previous history")
        void renewsHistoryExpiryOnReplacement() {
            long channelId = newChannel();
            goLive(channelId);
            sessionPages = List.of(List.of(session("s1", channelId, 1000L)));
            viewerCounter.aggregate();
            redis.expire(SESSION_BYTES_KEY, Duration.ofSeconds(20));
            nextRound();
            sessionPages = List.of(List.of(session("s1", channelId, 1001L)));

            viewerCounter.aggregate();

            assertThat(redis.getExpire(SESSION_BYTES_KEY, TimeUnit.MILLISECONDS)).isBetween(115_000L, 120_000L);
        }

        @Test
        @DisplayName("should preserve session history when MediaMTX fails on a later page")
        void preservesHistoryAfterLaterPageFails() {
            long channelId = newChannel();
            goLive(channelId);
            sessionPages = List.of(List.of(session("s1", channelId, 1000L), session("s2", channelId, 2000L)));
            viewerCounter.aggregate();
            nextRound();
            sessionPages = List.of(List.of(session("s1", channelId, 1001L)), List.of(session("s2", channelId, 2000L)));
            failingPage = 1;

            viewerCounter.aggregate();

            assertThat(redis.opsForHash().entries(SESSION_BYTES_KEY))
                    .containsExactlyInAnyOrderEntriesOf(Map.of("s1", "1000", "s2", "2000"));
        }

        @Test
        @DisplayName("should count only the session that gained bytes since the last successful round after MediaMTX recovers")
        void countsGrowthSincePreviousSuccess() throws Exception {
            long channelId = newChannel();
            goLive(channelId);
            sessionPages = List.of(List.of(session("s1", channelId, 1000L), session("s2", channelId, 2000L)));
            viewerCounter.aggregate();
            nextRound();
            failing = true;
            viewerCounter.aggregate();
            nextRound();
            failing = false;
            sessionPages = List.of(List.of(session("s1", channelId, 1001L), session("s2", channelId, 2000L)));

            viewerCounter.aggregate();

            assertThat(viewerCountOf(channelId)).isEqualTo(1L);
        }

        @Test
        @DisplayName("should preserve the newer snapshot when an expired round tries to publish")
        void rejectsExpiredRoundAfterSuccessorPublishes() throws Exception {
            long channelId = newChannel();
            long broadcastId = goLive(channelId);
            CountDownLatch oldReadEntered = new CountDownLatch(1);
            CountDownLatch allowOldReadToReturn = new CountDownLatch(1);
            AtomicLong oldReadStartedAt = new AtomicLong();
            AtomicLong oldReadReturnedAt = new AtomicLong();
            MediaMtxClient slowMediaMtx = mock(MediaMtxClient.class);
            when(slowMediaMtx.findHlsSessions()).thenAnswer(invocation -> {
                oldReadStartedAt.set(System.nanoTime());
                oldReadEntered.countDown();
                assertThat(allowOldReadToReturn.await(10, TimeUnit.SECONDS)).isTrue();
                oldReadReturnedAt.set(System.nanoTime());
                return List.of(new MediaMtxClient.HlsSession("stale", "live/" + channelId, "203.0.113.7:41000", 1L, ""));
            });
            ViewerCounter older = new ViewerCounter(slowMediaMtx, broadcastMapper, new ViewerSnapshot(redis), 5);
            ExecutorService executor = Executors.newSingleThreadExecutor();

            try {
                Future<?> oldRound = executor.submit(older::aggregate);
                assertThat(oldReadEntered.await(5, TimeUnit.SECONDS)).isTrue();
                long observedTtl = redis.getExpire(ViewerSnapshot.LOCK_KEY, TimeUnit.MILLISECONDS);
                assertThat(observedTtl).isPositive();
                await().atMost(Duration.ofSeconds(6)).pollInterval(Duration.ofMillis(25))
                        .until(() -> !redis.hasKey(ViewerSnapshot.LOCK_KEY));
                long leaseExpiredAt = System.nanoTime();

                sessionPages = List.of(List.of(session("new-a", channelId, 10L), session("new-b", channelId, 20L)));
                viewerCounter.aggregate();
                long newerPublishedAt = System.nanoTime();
                PublishedRound newer = publishedRound(broadcastId);
                assertThat(newer.id()).isNotNull();
                assertThat(newer.count()).isEqualTo(2L);
                assertThat(newer.bytes()).containsExactlyInAnyOrderEntriesOf(Map.of("new-a", "10", "new-b", "20"));

                allowOldReadToReturn.countDown();
                oldRound.get(5, TimeUnit.SECONDS);
                assertThat(oldReadStartedAt.get()).isLessThan(leaseExpiredAt);
                assertThat(leaseExpiredAt).isLessThan(newerPublishedAt);
                assertThat(newerPublishedAt).isLessThan(oldReadReturnedAt.get());
                PublishedRound afterStaleAttempt = publishedRound(broadcastId);
                System.out.printf("Expired viewer round: initial TTL=%dms, expiry observed after=%dms, "
                                + "newer=%s count=%d, final=%s count=%d, stale replaces=%d%n", observedTtl,
                        TimeUnit.NANOSECONDS.toMillis(leaseExpiredAt - oldReadStartedAt.get()),
                        newer.id(), newer.count(), afterStaleAttempt.id(), afterStaleAttempt.count(),
                        newer.equals(afterStaleAttempt) ? 0 : 1);

                assertThat(afterStaleAttempt).isEqualTo(newer);
            } finally {
                allowOldReadToReturn.countDown();
                executor.shutdownNow();
            }
        }

        // ── IP당 세션 한도(#40) ───────────────────────────────

        @Test
        @DisplayName("should store A=7 in the current snapshot when live channel A has 8 sessions from one IP and 2 from two other IPs")
        void storesLimitedCount() {
            long a = newChannel();
            long broadcastA = goLive(a);
            sessionPages = List.of(concat(concat(sessionsFrom("203.0.113.7", a, 8), sessionsFrom("203.0.113.8", a, 1)),
                    sessionsFrom("198.51.100.4", a, 1)));

            viewerCounter.aggregate();

            assertThat(currentSnapshot()).containsEntry(String.valueOf(broadcastA), "7");
        }

        @Test
        @DisplayName("should store A=5 and B=5 in the current snapshot when one IP has 5 sessions on live A and 5 on live B")
        void storesLimitPerPath() {
            long a = newChannel();
            long b = newChannel();
            long broadcastA = goLive(a);
            long broadcastB = goLive(b);
            sessionPages = List.of(concat(sessionsFrom("203.0.113.7", a, 5), sessionsFrom("203.0.113.7", b, 5)));

            viewerCounter.aggregate();

            assertThat(currentSnapshot())
                    .containsEntry(String.valueOf(broadcastA), "5")
                    .containsEntry(String.valueOf(broadcastB), "5");
        }

        @Test
        @DisplayName("should leave no viewer IP in any Redis key or value after aggregating")
        void leavesNoIpInRedis() {
            long a = newChannel();
            goLive(a);
            sessionPages = List.of(concat(sessionsFrom("203.0.113.7", a, 6), sessionsFrom("198.51.100.4", a, 2)));

            viewerCounter.aggregate();

            assertThat(redisDump()).doesNotContain("203.0.113.7", "198.51.100.4");
        }

        @Test
        @DisplayName("should leave no viewer IP in the log after aggregating")
        @ExtendWith(OutputCaptureExtension.class)
        void leavesNoIpInLog(CapturedOutput output) {
            long a = newChannel();
            goLive(a);
            sessionPages = List.of(concat(sessionsFrom("203.0.113.7", a, 6), sessionsFrom("198.51.100.4", a, 2)));

            viewerCounter.aggregate();

            // 집계 로그가 잡혔는지 먼저 본다 — 아무것도 안 잡혔으면 "IP가 없다"는 아무 뜻이 없다
            assertThat(output.getAll()).contains("시청자 수 집계 sessions=8")
                    .doesNotContain("203.0.113.7", "198.51.100.4");
        }
    }

    // 시청자수·재생수(#179). 방송을 끝내 broadcast에 남은 값으로 본다
    @Nested
    @DisplayName("watch numbers")
    class WatchNumbersAcrossRounds {

        private static SessionFixture watching(String id, long channelId, String ip, long bytes, String viewer,
                                               String play) {
            return new SessionFixture(id, "live/" + channelId, ip + ":41000", bytes,
                    "p=" + number(play) + "&v=" + number(viewer));
        }

        private static String number(String name) {
            return (name + "_".repeat(22)).substring(0, 22);
        }

        // 한 사람이 새로고침해 재생 번호만 다른 세션 2개와 다른 사람의 세션 1개
        private static List<SessionFixture> refreshedViewerAndAnother(long channelId, long bytes) {
            return List.of(watching("s1", channelId, "203.0.113.7", bytes, "viewerA", "play1"),
                    watching("s2", channelId, "203.0.113.7", bytes, "viewerA", "play2"),
                    watching("s3", channelId, "203.0.113.8", bytes, "viewerB", "play3"));
        }

        private void round(ViewerCounter counter, List<SessionFixture> sessions) {
            nextRound();
            sessionPages = List.of(sessions);
            counter.aggregate();
        }

        private record Saved(Long peak, Long viewers, Long plays) {
        }

        private Saved endAndRead(long channelId, long broadcastId) {
            broadcastService.onUnavailable("live/" + channelId);
            return jdbcTemplate.queryForObject(
                    "SELECT peak_viewers, viewers, plays FROM broadcast WHERE id = ? AND ended_at IS NOT NULL",
                    (rs, rowNum) -> new Saved(rs.getObject("peak_viewers", Long.class),
                            rs.getObject("viewers", Long.class), rs.getObject("plays", Long.class)), broadcastId);
        }

        private static List<String> numberKeys(long broadcastId) {
            return List.of("broadcast:viewers:" + broadcastId, "broadcast:plays:" + broadcastId);
        }

        private ViewerCounter counterWith(ViewerSnapshot snapshot) {
            return new ViewerCounter(mediaMtxClient, broadcastMapper, snapshot, 5);
        }

        @Test
        @DisplayName("should save two viewers and three plays and delete both keys when one viewer has two plays and another has one")
        void savesViewersAndPlays() {
            long channelId = newChannel();
            long broadcastId = goLive(channelId);

            round(viewerCounter, refreshedViewerAndAnother(channelId, 100L));
            assertThat(redis.countExistingKeys(numberKeys(broadcastId))).isEqualTo(2L);

            assertThat(endAndRead(channelId, broadcastId)).isEqualTo(new Saved(3L, 2L, 3L));
            assertThat(redis.countExistingKeys(numberKeys(broadcastId))).isZero();
        }

        @Test
        @DisplayName("should save the same viewers and plays as a single round when two servers alternate over several rounds")
        void countsOnceAcrossRoundsAndServers() {
            long single = newChannel();
            long singleBroadcast = goLive(single);
            round(viewerCounter, refreshedViewerAndAnother(single, 100L));
            long repeated = newChannel();
            long repeatedBroadcast = goLive(repeated);
            ViewerCounter otherServer = counterWith(new ViewerSnapshot(redis));

            round(viewerCounter, refreshedViewerAndAnother(repeated, 100L));
            round(otherServer, refreshedViewerAndAnother(repeated, 200L));
            round(viewerCounter, refreshedViewerAndAnother(repeated, 300L));
            round(otherServer, refreshedViewerAndAnother(repeated, 400L));

            assertThat(endAndRead(single, singleBroadcast)).isEqualTo(new Saved(3L, 2L, 3L));
            assertThat(endAndRead(repeated, repeatedBroadcast)).isEqualTo(new Saved(3L, 2L, 3L));
        }

        @Test
        @DisplayName("should save five viewers when seven numbered and three unnumbered sessions from one IP watch for several rounds")
        void limitsNumberedSessionsPerIp() {
            long channelId = newChannel();
            long broadcastId = goLive(channelId);

            for (long bytes : List.of(100L, 200L, 300L)) {
                List<SessionFixture> sessions = new ArrayList<>();
                // 번호 없는 세션의 id가 앞선다. 먼저 5개를 자르면 번호 있는 세션이 2개만 남는다
                for (int i = 1; i <= 3; i++) {
                    sessions.add(new SessionFixture("a" + i, "live/" + channelId, "203.0.113.7:4100" + i, bytes));
                }
                for (int i = 1; i <= 7; i++) {
                    sessions.add(watching("b" + i, channelId, "203.0.113.7", bytes, "viewer" + i, "play" + i));
                }
                Collections.rotate(sessions, (int) (bytes / 100));
                round(viewerCounter, sessions);
            }

            assertThat(endAndRead(channelId, broadcastId)).isEqualTo(new Saved(5L, 5L, 5L));
        }

        @Test
        @DisplayName("should set both number keys to expire in 24 hours again when the next round adds numbers")
        void renewsExpiry() {
            long channelId = newChannel();
            long broadcastId = goLive(channelId);
            round(viewerCounter, refreshedViewerAndAnother(channelId, 100L));
            numberKeys(broadcastId).forEach(key -> redis.expire(key, Duration.ofSeconds(60)));

            round(viewerCounter, refreshedViewerAndAnother(channelId, 200L));

            assertThat(numberKeys(broadcastId)).allSatisfy(
                    key -> assertThat(redis.getExpire(key)).isBetween(86_390L, 86_400L));
        }

        @Test
        @DisplayName("should save zero viewers and zero plays when every round succeeded and nobody watched")
        void savesZeroWhenNobodyWatched() {
            long channelId = newChannel();
            long broadcastId = goLive(channelId);

            round(viewerCounter, List.of());
            round(viewerCounter, List.of());

            assertThat(endAndRead(channelId, broadcastId)).isEqualTo(new Saved(0L, 0L, 0L));
        }

        @Test
        @DisplayName("should count sessions without valid numbers as concurrent viewers but leave them out of viewers and plays")
        void leavesOutInvalidNumbers() throws Exception {
            long channelId = newChannel();
            long broadcastId = goLive(channelId);
            String path = "live/" + channelId;

            round(viewerCounter, List.of(
                    watching("s1", channelId, "203.0.113.1", 100L, "viewerA", "play1"),
                    new SessionFixture("s2", path, "203.0.113.2:41000", 100L),
                    new SessionFixture("s3", path, "203.0.113.3:41000", 100L, "v=" + number("viewerC")),
                    new SessionFixture("s4", path, "203.0.113.4:41000", 100L,
                            "p=" + number("play4") + "&v=" + number("viewerD").substring(1)),
                    watching("s5", channelId, "203.0.113.5", 0L, "viewerE", "play5")));

            assertThat(viewerCountOf(channelId)).isEqualTo(5L);
            assertThat(endAndRead(channelId, broadcastId)).isEqualTo(new Saved(5L, 1L, 1L));
        }

        @Test
        @DisplayName("should publish the new concurrent count when adding numbers fails and count that viewer in the next successful round")
        void recoversAfterFailedAdd() throws Exception {
            long channelId = newChannel();
            long broadcastId = goLive(channelId);
            ViewerSnapshot failsOnce = spy(viewerSnapshot);
            doThrow(new RedisSystemException("fixture", null)).doCallRealMethod()
                    .when(failsOnce).addWatchNumbers(any(), any());
            ViewerCounter counter = counterWith(failsOnce);

            round(counter, refreshedViewerAndAnother(channelId, 100L));
            assertThat(viewerCountOf(channelId)).isEqualTo(3L);
            verify(failsOnce, times(1)).addWatchNumbers(any(), any());
            assertThat(redis.countExistingKeys(numberKeys(broadcastId))).isZero();
            round(counter, refreshedViewerAndAnother(channelId, 200L));

            assertThat(endAndRead(channelId, broadcastId)).isEqualTo(new Saved(3L, 2L, 3L));
        }

        @Test
        @DisplayName("should save null viewers and plays when counts were published but adding numbers failed in every round")
        void savesNullWhenNeverCounted() {
            long channelId = newChannel();
            long broadcastId = goLive(channelId);
            ViewerSnapshot alwaysFails = spy(viewerSnapshot);
            doThrow(new RedisSystemException("fixture", null)).when(alwaysFails).addWatchNumbers(any(), any());
            ViewerCounter counter = counterWith(alwaysFails);

            round(counter, refreshedViewerAndAnother(channelId, 100L));
            round(counter, refreshedViewerAndAnother(channelId, 200L));

            verify(alwaysFails, times(2)).addWatchNumbers(any(), any());
            assertThat(endAndRead(channelId, broadcastId)).isEqualTo(new Saved(3L, null, null));
        }

        @Test
        @DisplayName("should leave no viewer number in the log when adding numbers succeeds and when it fails")
        @ExtendWith(OutputCaptureExtension.class)
        void leavesNoNumberInLog(CapturedOutput output) {
            long channelId = newChannel();
            goLive(channelId);
            ViewerSnapshot failsLater = spy(viewerSnapshot);
            // 예외 메시지에 번호가 섞여 와도 적지 않는다
            ViewerCounter counter = counterWith(failsLater);

            round(counter, refreshedViewerAndAnother(channelId, 100L));
            doThrow(new RedisSystemException("PFADD " + number("viewerA") + " " + number("play1"), null))
                    .when(failsLater).addWatchNumbers(any(), any());
            round(counter, refreshedViewerAndAnother(channelId, 200L));

            // 두 회차의 로그가 잡혔는지 먼저 본다
            assertThat(output.getAll()).contains("시청자 수 집계 sessions=3")
                    .contains("시청자 번호 집계 실패 cause=RedisSystemException")
                    .doesNotContain("viewerA", "viewerB", "play1", "play2", "play3");
        }
    }

    // Redis 전체(키 이름과 값)를 한 문자열로. 자료형마다 읽는 명령이 다르다
    private String redisDump() {
        StringBuilder dump = new StringBuilder();
        for (String key : redis.keys("*")) {
            dump.append(key).append('\n');
            DataType type = redis.type(key);
            switch (type) {
                case STRING -> dump.append(redis.opsForValue().get(key));
                case HASH -> dump.append(redis.opsForHash().entries(key));
                case SET -> dump.append(redis.opsForSet().members(key));
                case ZSET -> dump.append(redis.opsForZSet().range(key, 0, -1));
                case LIST -> dump.append(redis.opsForList().range(key, 0, -1));
                default -> { }
            }
            dump.append('\n');
        }
        return dump.toString();
    }
}
