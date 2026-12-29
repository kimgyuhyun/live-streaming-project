package com.livestream.broadcast;

import static org.mockito.Mockito.doThrow;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.AdditionalAnswers.delegatesTo;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.livestream.TestcontainersConfiguration;
import com.livestream.UniqueSuffix;
import com.livestream.channel.StreamerApplicationReviewService;
import com.livestream.channel.StreamerApplicationService;
import com.livestream.member.MemberService;
import com.livestream.member.Role;
import com.livestream.member.SignUpRequest;
import com.sun.net.httpserver.HttpServer;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Timestamp;
import java.util.Base64;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.data.redis.RedisSystemException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.web.client.HttpServerErrorException;

// 훅은 MediaMTX가 보내는 그대로(Origin·세션 없음) 보안 필터를 모두 거쳐 부른다. 채널 상태는 공개 채널 API로 본다.
// 대조는 1분을 기다리지 않고 reconcile()을 직접 부른다. 그때 MediaMTX API는 테스트 설정의 주소(:19997)에 띄운 가짜다.
// 채널은 실제 흐름(가입 → 신청 → 승인)으로 만든다. DB를 테스트끼리 같이 쓰므로 매번 새로 만든다
@SpringBootTest
@AutoConfigureMockMvc
@Import(TestcontainersConfiguration.class)
class BroadcastIntegrationTest {

    private static final int FAKE_MEDIAMTX_PORT = 19997;
    private final Set<Long> metricsChannels = new HashSet<>();
    private final Set<Long> metricsBroadcasts = new HashSet<>();

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private MemberService memberService;

    @Autowired
    private StreamerApplicationService applicationService;

    @Autowired
    private StreamerApplicationReviewService reviewService;

    @Autowired
    private BroadcastService broadcastService;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private StringRedisTemplate redis;

    @Autowired
    private ViewerSnapshot viewerSnapshot;

    @Autowired
    private BroadcastMapper broadcastMapper;

    @Autowired
    private MediaMtxClient mediaMtxClient;

    // 테스트 설정(src/test/resources/config/application.yml)의 내부 비밀번호
    @Value("${app.mediamtx.api-password}")
    private String internalPassword;

    private static String unique() {
        return UniqueSuffix.next();
    }

    // 가입 → 신청 → 승인. 채널 id를 돌려준다
    private long newChannel() {
        long memberId = memberService.signUp(
                new SignUpRequest("b" + unique() + "@example.com", "abcd1234", "방송" + unique())).id();
        applicationService.apply(memberId, Role.MEMBER);
        long applicationId = jdbcTemplate.queryForObject(
                "SELECT id FROM streamer_application WHERE member_id = ? AND status = 'PENDING'", Long.class, memberId);
        reviewService.approve(applicationId);
        return jdbcTemplate.queryForObject("SELECT id FROM channel WHERE member_id = ?", Long.class, memberId);
    }

    private ResultActions hook(String event, String path) throws Exception {
        return mockMvc.perform(post("/internal/mediamtx/" + event).param("path", path));
    }

    private int liveCount(long channelId) {
        return jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM broadcast WHERE channel_id = ? AND ended_at IS NULL", Integer.class, channelId);
    }

    private ResultActions channelPage(long channelId) throws Exception {
        return mockMvc.perform(get("/api/channels/" + channelId));
    }

    // 가짜 MediaMTX API를 띄운 채로 대조를 한 번 돌린다. pathsJson은 /v3/paths/list의 items 배열 안쪽
    private void reconcileWith(String pathsJson) throws Exception {
        byte[] body = ("{\"pageCount\":1,\"itemCount\":1,\"items\":[" + pathsJson + "]}")
                .getBytes(StandardCharsets.UTF_8);
        HttpServer fakeMediaMtx = HttpServer.create(new InetSocketAddress("localhost", FAKE_MEDIAMTX_PORT), 0);
        fakeMediaMtx.createContext("/v3/paths/list", exchange -> {
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        fakeMediaMtx.start();
        try {
            broadcastService.reconcile();
        } finally {
            fakeMediaMtx.stop(0);
        }
    }

    // 경로 목록이 두 페이지인 가짜 MediaMTX로 대조를 한 번 돌린다. secondPage가 null이면 둘째 페이지는 500이다
    private void reconcileWithTwoPages(String firstPage, String secondPage) throws Exception {
        HttpServer fakeMediaMtx = HttpServer.create(new InetSocketAddress("localhost", FAKE_MEDIAMTX_PORT), 0);
        fakeMediaMtx.createContext("/v3/paths/list", exchange -> {
            boolean second = String.valueOf(exchange.getRequestURI().getQuery()).matches("(.*&)?page=1(&.*)?");
            String items = second ? secondPage : firstPage;
            byte[] body = ("{\"itemCount\":101,\"pageCount\":2,\"items\":[" + items + "]}")
                    .getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(items == null ? 500 : 200, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        fakeMediaMtx.start();
        try {
            broadcastService.reconcile();
        } finally {
            fakeMediaMtx.stop(0);
        }
    }

    private static String availablePath(String name) {
        return "{\"name\":\"" + name + "\",\"confName\":\"all_others\",\"ready\":true,\"available\":true,"
                + "\"online\":true,\"source\":{\"type\":\"rtmpConn\",\"id\":\"x\"},\"readers\":[]}";
    }

    private long startBroadcast(long channelId) throws Exception {
        metricsChannels.add(channelId);
        hook("available", "live/" + channelId).andExpect(status().isNoContent());
        long broadcastId = broadcastMapper.findLiveIdByChannelId(channelId).orElseThrow();
        metricsBroadcasts.add(broadcastId);
        return broadcastId;
    }

    @AfterEach
    void removeMetricsFixtures() {
        for (long broadcastId : metricsBroadcasts) {
            jdbcTemplate.update("DELETE FROM broadcast WHERE id = ?", broadcastId);
            redis.delete(List.of("broadcast:stats:" + broadcastId, "broadcast:viewers:" + broadcastId,
                    "broadcast:plays:" + broadcastId));
        }
        for (long channelId : metricsChannels) {
            redis.delete("chat:live:" + channelId);
            redis.delete("chat:participants:" + channelId);
        }
    }

    private void endBroadcast(long channelId) throws Exception {
        hook("unavailable", "live/" + channelId).andExpect(status().isNoContent());
    }

    private void seedStats(long broadcastId, long peak, long sum, long samples) {
        redis.opsForHash().putAll("broadcast:stats:" + broadcastId, Map.of(
                "peak", Long.toString(peak), "sum", Long.toString(sum), "samples", Long.toString(samples)));
    }

    private void seedParticipants(long channelId, String... members) {
        redis.opsForSet().add("chat:participants:" + channelId, members);
    }

    private record EndedBroadcast(Timestamp endedAt, Long peak, Long average, Long participants) {
    }

    private EndedBroadcast endedBroadcast(long broadcastId) {
        return jdbcTemplate.queryForObject("""
                SELECT ended_at, peak_viewers, average_viewers, chat_participants FROM broadcast WHERE id = ?
                """, (rs, rowNum) -> new EndedBroadcast(rs.getTimestamp("ended_at"),
                rs.getObject("peak_viewers", Long.class), rs.getObject("average_viewers", Long.class),
                rs.getObject("chat_participants", Long.class)), broadcastId);
    }

    private void assertSavedMetrics(EndedBroadcast state, Long peak, Long average, Long participants) {
        assertThat(state.endedAt()).isNotNull();
        assertThat(state.peak()).isEqualTo(peak);
        assertThat(state.average()).isEqualTo(average);
        assertThat(state.participants()).isEqualTo(participants);
    }

    private BroadcastService pauseAtEndUpdate(CountDownLatch arrived, CountDownLatch release) {
        var delegate = delegatesTo(broadcastMapper);
        BroadcastMapper pausingMapper = mock(BroadcastMapper.class, invocation -> {
            if (invocation.getMethod().getName().equals("endLive")) {
                arrived.countDown();
                assertThat(release.await(10, TimeUnit.SECONDS)).isTrue();
            }
            return delegate.answer(invocation);
        });
        return new BroadcastService(pausingMapper, mediaMtxClient, redis);
    }

    // 대조가 두 곳(DB·MediaMTX)을 읽는 사이에 훅이 끼어드는 순서를 매번 만든다. 송출 목록을 읽는 순간 duringListing을 실행한다
    private BroadcastService reconcilingWhile(Runnable duringListing, List<String> availablePaths) {
        MediaMtxClient listing = mock(MediaMtxClient.class);
        when(listing.findAvailablePaths()).thenAnswer(invocation -> {
            duringListing.run();
            return availablePaths;
        });
        return new BroadcastService(broadcastMapper, listing, redis);
    }

    @Nested
    @DisplayName("reconcile racing with hooks")
    class ReconcileRace {

        @Test
        @DisplayName("should keep a broadcast live when its start hook arrives right after MediaMTX was listed without it")
        void keepsBroadcastStartedAfterListing() throws Exception {
            long channelId = newChannel();

            reconcilingWhile(() -> broadcastService.onAvailable("live/" + channelId), List.of()).reconcile();

            assertThat(liveCount(channelId)).isEqualTo(1);
        }

        @Test
        @DisplayName("should keep the next broadcast live when the channel reconnects while reconcile is reading")
        void keepsReconnectedBroadcast() throws Exception {
            long channelId = newChannel();
            long previousId = startBroadcast(channelId);

            reconcilingWhile(() -> {
                broadcastService.onUnavailable("live/" + channelId);
                broadcastService.onAvailable("live/" + channelId);
            }, List.of()).reconcile();

            assertThat(broadcastMapper.findLiveIdByChannelId(channelId)).get().isNotEqualTo(previousId);
        }

        // 대조가 하나 더 만들려 해도 uk_broadcast_live_channel이 막는다
        @Test
        @DisplayName("should keep a single broadcast when the start hook arrives before the listing that already contains it")
        void keepsOneBroadcastWhenListingContainsIt() throws Exception {
            long channelId = newChannel();
            String path = "live/" + channelId;

            reconcilingWhile(() -> broadcastService.onAvailable(path), List.of(path)).reconcile();

            assertThat(jdbcTemplate.queryForObject("SELECT COUNT(*) FROM broadcast WHERE channel_id = ?",
                    Integer.class, channelId)).isEqualTo(1);
        }
    }

    @Nested
    @DisplayName("recent chat lifecycle")
    class RecentChat {
        @Test
        @DisplayName("should process an existing broadcast within the first minute without another start notification")
        void firstReconcile() throws Exception {
            long channel = newChannel();
            long current = startBroadcast(channel);
            String entry = channel + ":" + current;
            redis.opsForSet().remove("chat:logs", entry);
            try {
                var schedule = BroadcastReconciler.class.getDeclaredMethod("run")
                        .getAnnotation(org.springframework.scheduling.annotation.Scheduled.class);
                var delay = schedule.timeUnit().toSeconds(Math.max(0, schedule.initialDelay()));
                var chatSchedule = Class.forName("com.livestream.video.VideoScheduler").getDeclaredMethod("saveChat")
                        .getAnnotation(org.springframework.scheduling.annotation.Scheduled.class);
                assertThat(delay + chatSchedule.timeUnit().toSeconds(chatSchedule.fixedDelay())).isLessThan(60L);
                reconcileWith(availablePath("live/" + channel));
                assertThat(redis.opsForSet().isMember("chat:logs", entry)).isTrue();
            } finally {
                endBroadcast(channel);
                redis.opsForSet().remove("chat:logs", entry);
            }
        }

        @Test
        @DisplayName("should register existing broadcasts and preserve the previous stream when a replacement opens before the old close")
        void replacesStream() throws Exception {
            long channel = newChannel();
            long current = startBroadcast(channel);
            String previous = "chat:log:" + (current - 1);
            String active = "chat:log:" + current;
            redis.opsForValue().set("chat:live:" + channel, Long.toString(current - 1));
            redis.opsForStream().add(previous, java.util.Map.of("text", "old"));

            broadcastService.onAvailable("live/" + channel);

            assertThat(redis.hasKey(previous)).isTrue();
            assertThat(redis.opsForSet().isMember("chat:logs", channel + ":" + current)).isTrue();
            redis.opsForSet().remove("chat:logs", channel + ":" + current);
            assertThat(redis.opsForValue().get("chat:live:" + channel)).isEqualTo(Long.toString(current));
            redis.opsForStream().add(active, java.util.Map.of("text", "new"));
            broadcastService.onAvailable("live/" + channel);
            assertThat(redis.opsForStream().size(active)).isEqualTo(1L);
        }

        @Test
        @DisplayName("should retain the stream for processing and serve no history when a broadcast ends and restarts")
        void closesStream() throws Exception {
            long channel = newChannel();
            long oldId = startBroadcast(channel);
            String previous = "chat:log:" + oldId;
            redis.opsForStream().add(previous, java.util.Map.of("text", "old"));
            endBroadcast(channel);
            assertThat(redis.hasKey(previous)).isTrue();
            assertThat(redis.opsForSet().isMember("chat:logs", channel + ":" + oldId)).isTrue();
            redis.opsForSet().remove("chat:logs", channel + ":" + oldId);
            assertThat(redis.hasKey("chat:live:" + channel)).isFalse();
            long next = startBroadcast(channel);
            assertThat(next).isNotEqualTo(oldId);
            assertThat(redis.hasKey("chat:log:" + next)).isFalse();
        }
    }

    @Nested
    @DisplayName("chat participant lifecycle")
    class ChatParticipants {

        @Test
        @DisplayName("should reset chat participants for a new broadcast and keep them on duplicate start")
        void resetsNewBroadcast() throws Exception {
            long channelId = newChannel();
            String key = "chat:participants:" + channelId;
            redis.opsForSet().add(key, "old-member");

            hook("available", "live/" + channelId).andExpect(status().isNoContent());
            assertThat(redis.opsForSet().size(key)).isZero();

            redis.opsForSet().add(key, "current-member");
            hook("available", "live/" + channelId).andExpect(status().isNoContent());
            assertThat(redis.opsForSet().members(key)).containsExactly("current-member");
        }
    }

    @Nested
    @DisplayName("reconcile")
    class Reconcile {

        @Test
        @DisplayName("should save peak twelve rounded average eight and three chat participants when reconcile ends a missing broadcast")
        void savesStatsOnReconcile() throws Exception {
            long channelId = newChannel();
            long broadcastId = startBroadcast(channelId);
            seedStats(broadcastId, 12, 30, 4);
            seedParticipants(channelId, "one", "two", "three");

            reconcileWith(availablePath("720/" + channelId));

            assertSavedMetrics(endedBroadcast(broadcastId), 12L, 8L, 3L);
        }
    }

    @Nested
    @DisplayName("BroadcastService.end with watch numbers")
    class EndWithWatchNumbers {

        // 시청자 2명, 재생 3번을 센 방송
        private void seedNumbers(long broadcastId) {
            seedStats(broadcastId, 3, 6, 2);
            redis.opsForHash().put("broadcast:stats:" + broadcastId, "counted", "1");
            redis.opsForHyperLogLog().add("broadcast:viewers:" + broadcastId, "a", "b");
            redis.opsForHyperLogLog().add("broadcast:plays:" + broadcastId, "1", "2", "3");
        }

        private void assertSavedCounts(long broadcastId, long viewers, long plays) {
            Map<String, Object> row = jdbcTemplate.queryForMap(
                    "SELECT ended_at, viewers, plays FROM broadcast WHERE id = ?", broadcastId);
            assertThat(row.get("ended_at")).isNotNull();
            assertThat(row.get("viewers")).hasToString(Long.toString(viewers));
            assertThat(row.get("plays")).hasToString(Long.toString(plays));
        }

        @Test
        @DisplayName("should keep the broadcast live when reading the counts fails and end it with the counts at the next reconcile")
        void retriesAfterFailedRead() throws Exception {
            long channelId = newChannel();
            long broadcastId = startBroadcast(channelId);
            seedNumbers(broadcastId);
            ViewerSnapshot failsOnce = spy(viewerSnapshot);
            doThrow(new RedisSystemException("fixture", null)).doCallRealMethod()
                    .when(failsOnce).readViewerTotals(broadcastId);
            // 송출이 하나도 없는 MediaMTX
            BroadcastService server = new BroadcastService(broadcastMapper, mock(MediaMtxClient.class), redis, null,
                    failsOnce);

            assertThatThrownBy(() -> server.onUnavailable("live/" + channelId))
                    .isInstanceOf(RedisSystemException.class).hasMessageContaining("fixture");
            assertThat(liveCount(channelId)).isEqualTo(1);
            server.reconcile();

            assertSavedCounts(broadcastId, 2, 3);
        }

        @Test
        @DisplayName("should save the counts and close the chat when deleting the number keys fails")
        void closesChatAfterFailedDelete() throws Exception {
            long channelId = newChannel();
            long broadcastId = startBroadcast(channelId);
            seedNumbers(broadcastId);
            assertThat(redis.hasKey("chat:live:" + channelId)).isTrue();
            ViewerSnapshot failsToDelete = spy(viewerSnapshot);
            doThrow(new RedisSystemException("fixture", null)).when(failsToDelete).deleteWatchNumbers(broadcastId);
            BroadcastService server = new BroadcastService(broadcastMapper, mock(MediaMtxClient.class), redis, null,
                    failsToDelete);

            server.onUnavailable("live/" + channelId);

            assertSavedCounts(broadcastId, 2, 3);
            assertThat(redis.hasKey("chat:live:" + channelId)).isFalse();
        }
    }

    @Nested
    @DisplayName("readViewerTotals")
    class ReadViewerTotals {

        @Test
        @DisplayName("should round the average down below half and up at and above half when four samples are present")
        void roundsAtHalf() throws Exception {
            long broadcastId = startBroadcast(newChannel());
            seedStats(broadcastId, 12, 29, 4);
            assertThat(viewerSnapshot.readViewerTotals(broadcastId).averageViewers()).isEqualTo(7L);
            seedStats(broadcastId, 12, 30, 4);
            assertThat(viewerSnapshot.readViewerTotals(broadcastId).averageViewers()).isEqualTo(8L);
            seedStats(broadcastId, 12, 31, 4);
            assertThat(viewerSnapshot.readViewerTotals(broadcastId).averageViewers()).isEqualTo(8L);
        }
    }

    @Nested
    @DisplayName("onUnavailable")
    class OnUnavailable {

        // 재연결 뒤 이전 연결의 종료 훅이 늦게 온다. 그때 MediaMTX는 새 연결로 송출을 받고 있다
        @Test
        @DisplayName("should keep the broadcast live when the unavailable hook of the previous connection arrives after the reconnect")
        void keepsReconnectedBroadcast() throws Exception {
            long channelId = newChannel();
            startBroadcast(channelId);
            endBroadcast(channelId);
            long reconnectedId = startBroadcast(channelId);
            byte[] body = availablePath("live/" + channelId).getBytes(StandardCharsets.UTF_8);
            HttpServer fakeMediaMtx = HttpServer.create(new InetSocketAddress("localhost", FAKE_MEDIAMTX_PORT), 0);
            fakeMediaMtx.createContext("/v3/paths/get/live/" + channelId, exchange -> {
                exchange.getResponseHeaders().add("Content-Type", "application/json");
                exchange.sendResponseHeaders(200, body.length);
                exchange.getResponseBody().write(body);
                exchange.close();
            });
            fakeMediaMtx.start();
            try {
                endBroadcast(channelId);
            } finally {
                fakeMediaMtx.stop(0);
            }

            assertThat(broadcastMapper.findLiveIdByChannelId(channelId)).contains(reconnectedId);
        }

        @Test
        @DisplayName("should save peak twelve rounded average eight and three chat participants when the unavailable hook ends a broadcast")
        void savesStatsOnHook() throws Exception {
            long channelId = newChannel();
            long broadcastId = startBroadcast(channelId);
            seedStats(broadcastId, 12, 30, 4);
            seedParticipants(channelId, "one", "two", "three");

            endBroadcast(channelId);

            assertSavedMetrics(endedBroadcast(broadcastId), 12L, 8L, 3L);
        }

        @Test
        @DisplayName("should end the broadcast with null peak and average when its viewer hash is absent")
        void endsWithoutViewerHash() throws Exception {
            long channelId = newChannel();
            long broadcastId = startBroadcast(channelId);
            seedParticipants(channelId, "one");
            assertThat(redis.hasKey("broadcast:stats:" + broadcastId)).isFalse();

            endBroadcast(channelId);

            assertSavedMetrics(endedBroadcast(broadcastId), null, null, 1L);
        }

        @Test
        @DisplayName("should end the broadcast with null chat participants when the chat marker identifies another broadcast")
        void endsWithMismatchedChatMarker() throws Exception {
            long channelId = newChannel();
            long broadcastId = startBroadcast(channelId);
            long otherId = startBroadcast(newChannel());
            seedStats(broadcastId, 5, 9, 3);
            redis.opsForValue().set("chat:live:" + channelId, Long.toString(otherId));
            seedParticipants(channelId, "other");

            endBroadcast(channelId);

            assertSavedMetrics(endedBroadcast(broadcastId), 5L, 3L, null);
        }

        @Test
        @DisplayName("should clear a stale chat marker and participants when the current broadcast ends without a new live broadcast")
        void clearsStaleChatAfterEnd() throws Exception {
            long channelId = newChannel();
            long previousId = startBroadcast(channelId);
            endBroadcast(channelId);
            long currentId = startBroadcast(channelId);
            String marker = "chat:live:" + channelId;
            String participants = "chat:participants:" + channelId;
            redis.opsForValue().set(marker, Long.toString(previousId));
            seedParticipants(channelId, "old-member");
            assertThat(currentId).isNotEqualTo(previousId);
            assertThat(redis.opsForValue().get(marker)).isEqualTo(Long.toString(previousId));
            assertThat(redis.opsForSet().members(participants)).containsExactly("old-member");

            endBroadcast(channelId);

            assertThat(broadcastMapper.findLiveIdByChannelId(channelId)).isEmpty();
            assertThat(redis.hasKey(marker)).as("stale live marker").isFalse();
            assertThat(redis.hasKey(participants)).as("stale participant set").isFalse();
        }

        @Test
        @DisplayName("should keep the first end time and metric values when the same unavailable hook runs again")
        void preservesStatsOnDuplicateHook() throws Exception {
            long channelId = newChannel();
            long broadcastId = startBroadcast(channelId);
            seedStats(broadcastId, 12, 30, 4);
            seedParticipants(channelId, "one", "two", "three");

            endBroadcast(channelId);
            EndedBroadcast first = endedBroadcast(broadcastId);
            seedStats(broadcastId, 25, 80, 4);
            endBroadcast(channelId);

            assertThat(endedBroadcast(broadcastId)).isEqualTo(first);
            assertSavedMetrics(first, 12L, 8L, 3L);
        }

        @Test
        @DisplayName("should commit one end time and one set of metrics without errors when two instances end the same broadcast together")
        void onlyFirstConcurrentEndCommits() throws Exception {
            long channelId = newChannel();
            long broadcastId = startBroadcast(channelId);
            String path = "live/" + channelId;
            seedStats(broadcastId, 12, 30, 4);
            seedParticipants(channelId, "one", "two", "three");
            CountDownLatch firstAtUpdate = new CountDownLatch(1);
            CountDownLatch secondAtUpdate = new CountDownLatch(1);
            CountDownLatch releaseFirst = new CountDownLatch(1);
            CountDownLatch releaseSecond = new CountDownLatch(1);
            BroadcastService firstServer = pauseAtEndUpdate(firstAtUpdate, releaseFirst);
            BroadcastService secondServer = pauseAtEndUpdate(secondAtUpdate, releaseSecond);

            try (ExecutorService requests = Executors.newFixedThreadPool(2)) {
                try {
                    var first = requests.submit(() -> firstServer.onUnavailable(path));
                    assertThat(firstAtUpdate.await(10, TimeUnit.SECONDS)).isTrue();
                    seedStats(broadcastId, 25, 80, 4);
                    seedParticipants(channelId, "four");
                    var second = requests.submit(() -> secondServer.onUnavailable(path));
                    assertThat(secondAtUpdate.await(10, TimeUnit.SECONDS)).isTrue();
                    assertThat(endedBroadcast(broadcastId).endedAt()).isNull();

                    releaseFirst.countDown();
                    first.get(10, TimeUnit.SECONDS);
                    EndedBroadcast firstCommit = endedBroadcast(broadcastId);
                    releaseSecond.countDown();
                    second.get(10, TimeUnit.SECONDS);
                    EndedBroadcast finalState = endedBroadcast(broadcastId);

                    System.out.printf("Concurrent ends: arrivals=2 completed=2 exceptions=0 first=%s final=%s%n",
                            firstCommit, finalState);
                    assertThat(finalState).isEqualTo(firstCommit);
                    assertSavedMetrics(firstCommit, 12L, 8L, 3L);
                } finally {
                    releaseFirst.countDown();
                    releaseSecond.countDown();
                }
            }
        }

        @Test
        @DisplayName("should retain the earlier broadcast metrics when a later broadcast of the same channel ends")
        void retainsMetricsAfterAnotherBroadcast() throws Exception {
            long channelId = newChannel();
            long firstId = startBroadcast(channelId);
            seedStats(firstId, 12, 30, 4);
            seedParticipants(channelId, "one", "two", "three");
            endBroadcast(channelId);
            EndedBroadcast first = endedBroadcast(firstId);

            long secondId = startBroadcast(channelId);
            seedStats(secondId, 25, 80, 4);
            seedParticipants(channelId, "one", "four");
            endBroadcast(channelId);

            assertThat(endedBroadcast(firstId)).isEqualTo(first);
            assertSavedMetrics(first, 12L, 8L, 3L);
            assertSavedMetrics(endedBroadcast(secondId), 25L, 20L, 2L);
        }

        @Test
        @DisplayName("should leave the next broadcast live with its own chat participants when an overlapping old end finishes late")
        void lateEndLeavesNextBroadcastLive() throws Exception {
            long channelId = newChannel();
            long firstId = startBroadcast(channelId);
            seedStats(firstId, 12, 30, 4);
            seedParticipants(channelId, "first-member");
            CountDownLatch lateAtUpdate = new CountDownLatch(1);
            CountDownLatch releaseLate = new CountDownLatch(1);
            BroadcastService lateServer = pauseAtEndUpdate(lateAtUpdate, releaseLate);

            try (ExecutorService requests = Executors.newSingleThreadExecutor()) {
                try {
                    var late = requests.submit(() -> lateServer.onUnavailable("live/" + channelId));
                    assertThat(lateAtUpdate.await(10, TimeUnit.SECONDS)).isTrue();
                    endBroadcast(channelId);
                    EndedBroadcast firstCommit = endedBroadcast(firstId);
                    long nextId = startBroadcast(channelId);
                    seedParticipants(channelId, "next-member");
                    assertThat(broadcastMapper.findLiveIdByChannelId(channelId)).contains(nextId);

                    releaseLate.countDown();
                    late.get(10, TimeUnit.SECONDS);
                    var nextLive = broadcastMapper.findLiveIdByChannelId(channelId);
                    var participants = redis.opsForSet().members("chat:participants:" + channelId);

                    System.out.printf("Delayed old end: next live=%b next participants=%d%n",
                            nextLive.equals(java.util.Optional.of(nextId)), participants.size());
                    assertThat(nextLive).contains(nextId);
                    assertThat(redis.opsForValue().get("chat:live:" + channelId)).isEqualTo(Long.toString(nextId));
                    assertThat(participants).containsExactly("next-member");
                    assertThat(endedBroadcast(firstId)).isEqualTo(firstCommit);
                } finally {
                    releaseLate.countDown();
                }
            }
        }

        @Test
        @DisplayName("should preserve the next broadcast thumbnail when a latch pauses the old end after reading its broadcast id until a second server ends it and the next broadcast thumbnail has been published")
        void lateEndPreservesNextThumbnail(@TempDir Path directory) throws Exception {
            long channelId = newChannel();
            long firstId = startBroadcast(channelId);
            String path = "live/" + channelId;
            ThumbnailFiles thumbnails = new ThumbnailFiles(directory);
            ViewerSnapshot delayedSnapshot = spy(viewerSnapshot);
            CountDownLatch readOldStats = new CountDownLatch(1);
            CountDownLatch finishOldEnd = new CountDownLatch(1);
            doAnswer(invocation -> {
                Object stats = invocation.callRealMethod();
                readOldStats.countDown();
                assertThat(finishOldEnd.await(10, TimeUnit.SECONDS)).isTrue();
                return stats;
            }).when(delayedSnapshot).readViewerTotals(firstId);
            BroadcastService delayedServer = new BroadcastService(broadcastMapper, mediaMtxClient, redis,
                    thumbnails, delayedSnapshot);
            BroadcastService secondServer = new BroadcastService(broadcastMapper, mediaMtxClient, redis,
                    thumbnails, viewerSnapshot);
            Path published = directory.resolve(channelId + ".jpg");

            try (ExecutorService requests = Executors.newSingleThreadExecutor()) {
                try {
                    var pendingEnd = requests.submit(() -> delayedServer.onUnavailable(path));
                    assertThat(readOldStats.await(10, TimeUnit.SECONDS)).isTrue();
                    secondServer.onUnavailable(path);
                    assertThat(endedBroadcast(firstId).endedAt()).isNotNull();
                    long nextId = startBroadcast(channelId);
                    assertThat(nextId).isNotEqualTo(firstId);
                    assertThat(thumbnails.replace(channelId, temporary -> {
                        assertThatCode(() -> Files.writeString(temporary, "next broadcast frame"))
                                .doesNotThrowAnyException();
                        return true;
                    }, () -> broadcastMapper.findLiveIdByChannelId(channelId).orElseThrow() == nextId)).isTrue();
                    assertThat(published).hasContent("next broadcast frame");

                    finishOldEnd.countDown();
                    pendingEnd.get(10, TimeUnit.SECONDS);

                    var nextLive = broadcastMapper.findLiveIdByChannelId(channelId);
                    System.out.printf("Delayed old end: second broadcast live=%b published thumbnail present=%b%n",
                            nextLive.orElse(0L) == nextId, Files.exists(published));
                    assertThat(nextLive).contains(nextId);
                    assertThat(published).hasContent("next broadcast frame");
                } finally {
                    finishOldEnd.countDown();
                }
            }
        }

        @Test
        @DisplayName("should distinguish an empty participant set from an absent chat marker when ending broadcasts")
        void separatesZeroFromUnknownParticipants() throws Exception {
            long zeroChannel = newChannel();
            long unknownChannel = newChannel();
            long zeroBroadcast = startBroadcast(zeroChannel);
            long unknownBroadcast = startBroadcast(unknownChannel);
            redis.delete("chat:live:" + unknownChannel);
            seedParticipants(unknownChannel, "unmatched");

            endBroadcast(zeroChannel);
            endBroadcast(unknownChannel);

            assertSavedMetrics(endedBroadcast(zeroBroadcast), null, null, 0L);
            assertSavedMetrics(endedBroadcast(unknownBroadcast), null, null, null);
        }
    }

    @Nested
    @DisplayName("BroadcastIntegration")
    class Integration {

        @Test
        @DisplayName("should set the live chat key when the broadcast starts")
        void setsLiveChatKeyWhenStarting() throws Exception {
            long channelId = newChannel();

            hook("available", "live/" + channelId).andExpect(status().isNoContent());

            assertThat(redis.hasKey("chat:live:" + channelId)).isTrue();
        }

        @Test
        @DisplayName("should restore the live chat key when the broadcast is already running")
        void restoresLiveChatKeyForExistingBroadcast() throws Exception {
            long channelId = newChannel();
            hook("available", "live/" + channelId).andExpect(status().isNoContent());
            redis.delete("chat:live:" + channelId);

            hook("available", "live/" + channelId).andExpect(status().isNoContent());

            assertThat(redis.hasKey("chat:live:" + channelId)).isTrue();
        }

        @Test
        @DisplayName("should remove the live chat key when no live broadcast exists in the database")
        void removesStaleLiveChatKeyDuringReconcile() throws Exception {
            long channelId = newChannel();
            redis.opsForValue().set("chat:live:" + channelId, "true");

            reconcileWith("");

            assertThat(redis.hasKey("chat:live:" + channelId)).isFalse();
        }

        @Test
        @DisplayName("should set the live chat key when a live broadcast exists in the database")
        void restoresMissingLiveChatKeyDuringReconcile() throws Exception {
            long channelId = newChannel();
            hook("available", "live/" + channelId).andExpect(status().isNoContent());
            redis.delete("chat:live:" + channelId);

            reconcileWith(availablePath("live/" + channelId));

            assertThat(redis.hasKey("chat:live:" + channelId)).isTrue();
        }

        @Test
        @DisplayName("should remove the live chat key when the unavailable hook ends the broadcast")
        void removesLiveChatKeyWhenEnding() throws Exception {
            long channelId = newChannel();
            hook("available", "live/" + channelId).andExpect(status().isNoContent());
            redis.opsForValue().set("chat:live:" + channelId, "true");

            hook("unavailable", "live/" + channelId).andExpect(status().isNoContent());

            assertThat(redis.hasKey("chat:live:" + channelId)).isFalse();
        }

        @Test
        @DisplayName("should create a live broadcast with a start time and show the channel as live when the available notice for live and the channel id arrives")
        void startsBroadcastOnAvailable() throws Exception {
            long channelId = newChannel();

            hook("available", "live/" + channelId).andExpect(status().isNoContent());

            Map<String, Object> broadcast = jdbcTemplate.queryForMap(
                    "SELECT started_at, ended_at FROM broadcast WHERE channel_id = ?", channelId);
            assertThat(broadcast.get("STARTED_AT")).isNotNull();
            assertThat(broadcast.get("ENDED_AT")).isNull();
            channelPage(channelId).andExpect(jsonPath("$.live").value(true));
        }

        @Test
        @DisplayName("should keep one live broadcast when the same available notice arrives twice")
        void keepsOneBroadcastOnRepeatedNotice() throws Exception {
            long channelId = newChannel();

            hook("available", "live/" + channelId).andExpect(status().isNoContent());
            hook("available", "live/" + channelId).andExpect(status().isNoContent());

            assertThat(liveCount(channelId)).isEqualTo(1);
        }

        @Test
        @DisplayName("should stamp the end time and show the channel as offline when the unavailable notice arrives")
        void endsBroadcastOnUnavailable() throws Exception {
            long channelId = newChannel();
            hook("available", "live/" + channelId).andExpect(status().isNoContent());

            hook("unavailable", "live/" + channelId).andExpect(status().isNoContent());

            assertThat(jdbcTemplate.queryForObject(
                    "SELECT COUNT(*) FROM broadcast WHERE channel_id = ? AND ended_at IS NOT NULL",
                    Integer.class, channelId)).isEqualTo(1);
            channelPage(channelId).andExpect(jsonPath("$.live").value(false));
        }

        // 종료는 진행 중 방송에만 찍는다. 끝난 방송의 종료 시각까지 다시 찍으면 방송 기록이 틀어진다
        @Test
        @DisplayName("should keep the end time of an earlier broadcast when a later broadcast of the same channel ends")
        void keepsEarlierEndTime() throws Exception {
            long channelId = newChannel();
            hook("available", "live/" + channelId).andExpect(status().isNoContent());
            hook("unavailable", "live/" + channelId).andExpect(status().isNoContent());
            String firstEnd = "SELECT TO_CHAR(ended_at, 'YYYY-MM-DD HH24:MI:SS.FF6') FROM broadcast"
                    + " WHERE channel_id = ? ORDER BY id FETCH FIRST 1 ROW ONLY";
            String endedBefore = jdbcTemplate.queryForObject(firstEnd, String.class, channelId);

            hook("available", "live/" + channelId).andExpect(status().isNoContent());
            hook("unavailable", "live/" + channelId).andExpect(status().isNoContent());

            assertThat(jdbcTemplate.queryForObject(firstEnd, String.class, channelId)).isEqualTo(endedBefore);
        }

        @Test
        @DisplayName("should not start a broadcast when the available notice is for 720 and the channel id")
        void ignoresAvailableOutsideLive() throws Exception {
            long channelId = newChannel();

            hook("available", "720/" + channelId).andExpect(status().isNoContent());

            assertThat(jdbcTemplate.queryForObject(
                    "SELECT COUNT(*) FROM broadcast WHERE channel_id = ?", Integer.class, channelId)).isZero();
        }

        @Test
        @DisplayName("should not end the live broadcast when the unavailable notice is for 720 and the channel id")
        void ignoresUnavailableOutsideLive() throws Exception {
            long channelId = newChannel();
            hook("available", "live/" + channelId).andExpect(status().isNoContent());

            hook("unavailable", "720/" + channelId).andExpect(status().isNoContent());

            assertThat(liveCount(channelId)).isEqualTo(1);
        }

        @Test
        @DisplayName("should start the broadcast when reconcile finds the channel available in MediaMTX without a live broadcast")
        void reconcileStartsMissingBroadcast() throws Exception {
            long channelId = newChannel();

            reconcileWith(availablePath("live/" + channelId));

            assertThat(liveCount(channelId)).isEqualTo(1);
        }

        @Test
        @DisplayName("should end the broadcast when reconcile finds it live in the database but not in MediaMTX")
        void reconcileEndsStaleBroadcast() throws Exception {
            long channelId = newChannel();
            hook("available", "live/" + channelId).andExpect(status().isNoContent());

            reconcileWith(availablePath("720/" + channelId));

            assertThat(liveCount(channelId)).isZero();
        }

        @Test
        @DisplayName("should keep a broadcast live when reconcile finds it on the second page of the MediaMTX list")
        void reconcileReadsSecondPage() throws Exception {
            long channelId = newChannel();
            hook("available", "live/" + channelId).andExpect(status().isNoContent());

            reconcileWithTwoPages(availablePath("720/1"), availablePath("live/" + channelId));

            assertThat(liveCount(channelId)).isEqualTo(1);
        }

        @Test
        @DisplayName("should end nothing when a later page of the MediaMTX list fails")
        void reconcileEndsNothingWhenLaterPageFails() throws Exception {
            long channelId = newChannel();
            hook("available", "live/" + channelId).andExpect(status().isNoContent());

            assertThatThrownBy(() -> reconcileWithTwoPages(availablePath("720/1"), null))
                    .isInstanceOf(HttpServerErrorException.class);

            assertThat(liveCount(channelId)).isEqualTo(1);
        }

        // defect-repro 골격: 모든 스레드가 준비된 뒤 한꺼번에 시작 처리 함수를 부른다(서버 2대 이상이 같은 채널을 동시에 시작 처리).
        // 스레드 수는 커넥션 풀(Hikari 기본 10)보다 작게 둔다
        @Test
        @DisplayName("should keep one live broadcast when two servers start the same channel at the same time")
        void keepsOneBroadcastUnderConcurrentStarts() throws Exception {
            long channelId = newChannel();
            int threads = 8;
            ExecutorService pool = Executors.newFixedThreadPool(threads);
            CountDownLatch ready = new CountDownLatch(threads);
            CountDownLatch start = new CountDownLatch(1);
            CountDownLatch done = new CountDownLatch(threads);
            for (int i = 0; i < threads; i++) {
                pool.submit(() -> {
                    ready.countDown();
                    try {
                        start.await();
                        broadcastService.onAvailable("live/" + channelId);
                    } catch (Exception e) {
                        // 시작 처리가 던진 예외는 세지 않는다. 결과는 DB의 진행 중 방송 수로만 본다
                    } finally {
                        done.countDown();
                    }
                });
            }
            if (!ready.await(10, TimeUnit.SECONDS)) {
                throw new IllegalStateException("준비되지 않은 스레드가 있다");
            }
            start.countDown();
            if (!done.await(30, TimeUnit.SECONDS)) {
                throw new IllegalStateException("끝나지 않은 스레드가 있다");
            }
            pool.shutdown();

            assertThat(liveCount(channelId)).isEqualTo(1);
        }

        // 진 쪽이 예외를 내면 훅은 500, 대조는 그 회차가 중간에 멈춘다. 같은 골격으로 던진 예외 수를 센다
        @Test
        @DisplayName("should let no start call throw when two servers start the same channel at the same time")
        void noStartCallThrowsUnderConcurrency() throws Exception {
            long channelId = newChannel();
            int threads = 8;
            ExecutorService pool = Executors.newFixedThreadPool(threads);
            CountDownLatch ready = new CountDownLatch(threads);
            CountDownLatch start = new CountDownLatch(1);
            CountDownLatch done = new CountDownLatch(threads);
            AtomicInteger thrown = new AtomicInteger();
            for (int i = 0; i < threads; i++) {
                pool.submit(() -> {
                    ready.countDown();
                    try {
                        start.await();
                        broadcastService.onAvailable("live/" + channelId);
                    } catch (Exception e) {
                        thrown.incrementAndGet();
                    } finally {
                        done.countDown();
                    }
                });
            }
            if (!ready.await(10, TimeUnit.SECONDS)) {
                throw new IllegalStateException("준비되지 않은 스레드가 있다");
            }
            start.countDown();
            if (!done.await(30, TimeUnit.SECONDS)) {
                throw new IllegalStateException("끝나지 않은 스레드가 있다");
            }
            pool.shutdown();

            assertThat(thrown.get()).isZero();
        }

        @Test
        @DisplayName("should send the internal password as basic auth to the MediaMTX API when reconciling")
        void reconcileSendsBasicAuth() throws Exception {
            AtomicReference<String> authorization = new AtomicReference<>();
            byte[] body = "{\"pageCount\":0,\"itemCount\":0,\"items\":[]}".getBytes(StandardCharsets.UTF_8);
            HttpServer fakeMediaMtx = HttpServer.create(new InetSocketAddress("localhost", FAKE_MEDIAMTX_PORT), 0);
            fakeMediaMtx.createContext("/v3/paths/list", exchange -> {
                authorization.set(exchange.getRequestHeaders().getFirst("Authorization"));
                exchange.getResponseHeaders().add("Content-Type", "application/json");
                exchange.sendResponseHeaders(200, body.length);
                exchange.getResponseBody().write(body);
                exchange.close();
            });
            fakeMediaMtx.start();
            try {
                broadcastService.reconcile();
            } finally {
                fakeMediaMtx.stop(0);
            }

            String expected = "Basic " + Base64.getEncoder().encodeToString(
                    (MediaMtxApiAuthService.INTERNAL_USER + ":" + internalPassword).getBytes(StandardCharsets.UTF_8));
            assertThat(authorization.get()).isEqualTo(expected);
        }
    }

    @Nested
    @DisplayName("onUnavailable chat cleanup")
    class UnavailableChatCleanup {

        @Test
        @DisplayName("should clear chat participants when the broadcast ends")
        void clearsEndedBroadcast() throws Exception {
            long channelId = newChannel();
            startBroadcast(channelId);
            String key = "chat:participants:" + channelId;
            redis.opsForSet().add(key, "participant");

            endBroadcast(channelId);

            assertThat(redis.hasKey(key)).isFalse();
        }
    }
}
