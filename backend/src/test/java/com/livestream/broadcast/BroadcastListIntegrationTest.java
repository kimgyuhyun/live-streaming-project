package com.livestream.broadcast;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.livestream.TestcontainersConfiguration;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;
import java.util.stream.StreamSupport;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.MockMvc;

// 판은 집계(MediaMTX)를 거치지 않고 viewerSnapshot.write를 직접 불러 만든다. 집계가 write에 무엇을 넘기는지는 ViewerCounterTest가 본다.
// DB를 다른 테스트와 같이 쓰므로 매 테스트 앞에서 진행 중 방송을 모두 끝낸다 — 목록은 진행 중 방송 전부라 남의 방송이 섞이면 안 된다.
// 채널·방송은 JDBC로 바로 넣는다(시작 시각을 정해야 하고, 25개를 가입·승인으로 만들면 느리다).
// "판 만료"는 그 판의 키를 지워 흉내 낸다(2분을 기다리지 않는다). 만료 시간 자체는 rank 키의 TTL로 본다
@SpringBootTest
@AutoConfigureMockMvc
@Import(TestcontainersConfiguration.class)
class BroadcastListIntegrationTest {

    private static final LocalDateTime BASE = LocalDateTime.of(2026, 11, 29, 10, 0);

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private ViewerSnapshot viewerSnapshot;

    @Autowired
    private StringRedisTemplate redis;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @BeforeEach
    void endAllBroadcasts() {
        jdbcTemplate.update("UPDATE broadcast SET ended_at = SYSTIMESTAMP WHERE ended_at IS NULL");
        redis.delete(List.of(ViewerSnapshot.LOCK_KEY, ViewerSnapshot.CURRENT_KEY));
    }

    private static String unique() {
        return String.valueOf(ThreadLocalRandom.current().nextInt(100_000_000, 1_000_000_000));
    }

    // 회원·채널을 만들고 그 채널에서 startedAt에 시작한 진행 중 방송을 넣는다
    private LiveBroadcast goLive(LocalDateTime startedAt) {
        String key = unique();
        jdbcTemplate.update("INSERT INTO member (email, password_hash, nickname, role) VALUES (?, 'x', ?, 'STREAMER')",
                "l" + key + "@example.com", "l" + key);
        long memberId = jdbcTemplate.queryForObject("SELECT id FROM member WHERE nickname = ?", Long.class, "l" + key);
        jdbcTemplate.update("INSERT INTO channel (member_id, name) VALUES (?, ?)", memberId, "채널" + key);
        long channelId = jdbcTemplate.queryForObject("SELECT id FROM channel WHERE member_id = ?", Long.class, memberId);
        jdbcTemplate.update("INSERT INTO broadcast (channel_id, started_at) VALUES (?, ?)", channelId,
                Timestamp.valueOf(startedAt));
        long broadcastId = jdbcTemplate.queryForObject(
                "SELECT id FROM broadcast WHERE channel_id = ? AND ended_at IS NULL", Long.class, channelId);
        return new LiveBroadcast(broadcastId, channelId, startedAt);
    }

    // count개의 진행 중 방송. 앞일수록 먼저 시작했다
    private List<LiveBroadcast> goLive(int count) {
        List<LiveBroadcast> live = new ArrayList<>();
        for (int i = 0; i < count; i++) {
            live.add(goLive(BASE.plusMinutes(i)));
        }
        return live;
    }

    // 판 하나를 쓴다. viewers[i]가 live[i]의 시청자 수. 쓴 판 번호를 돌려준다
    private long writeSnapshot(List<LiveBroadcast> live, long... viewers) {
        Map<Long, Long> counts = new HashMap<>();
        for (int i = 0; i < live.size(); i++) {
            counts.put(live.get(i).id(), viewers[i]);
        }
        redis.delete(ViewerSnapshot.LOCK_KEY);
        String ownerToken = "broadcast-list-test";
        assertThat(viewerSnapshot.tryLock(ownerToken)).isTrue();
        assertThat(viewerSnapshot.write(ownerToken, live, counts, Map.of())).isTrue();
        return Long.parseLong(redis.opsForValue().get(ViewerSnapshot.CURRENT_KEY));
    }

    private static String rankKey(long snapshot) {
        return "viewers:" + snapshot + ":rank";
    }

    private static String countKey(long snapshot) {
        return "viewers:" + snapshot + ":count";
    }

    // 판이 만료된 것처럼 그 판의 키를 지운다
    private void expire(long snapshot) {
        redis.delete(List.of(rankKey(snapshot), countKey(snapshot)));
    }

    // 지금 판의 순위(방송 id, 시청자 수 많은 순)
    private List<Long> currentRank() {
        String snapshot = redis.opsForValue().get(ViewerSnapshot.CURRENT_KEY);
        return redis.opsForZSet().reverseRange("viewers:" + snapshot + ":rank", 0, -1).stream()
                .map(member -> Long.parseLong(member.substring(member.lastIndexOf(':') + 1)))
                .toList();
    }

    private static List<Long> idsOf(List<LiveBroadcast> live) {
        return live.stream().map(LiveBroadcast::id).toList();
    }

    private JsonNode list(String query) throws Exception {
        MockHttpServletResponse response = mockMvc.perform(get("/api/broadcasts" + query)).andReturn().getResponse();
        return objectMapper.readTree(response.getContentAsString());
    }

    private static List<Long> idsOf(JsonNode body) {
        return StreamSupport.stream(body.get("items").spliterator(), false)
                .map(item -> item.get("broadcastId").asLong())
                .toList();
    }

    @Nested
    @DisplayName("ViewerSnapshot.write")
    class Write {

        @Test
        @DisplayName("should rank a broadcast with 9 viewers ahead of one with 5 when both are in the snapshot")
        void ranksMoreViewersFirst() {
            LiveBroadcast five = goLive(BASE);
            LiveBroadcast nine = goLive(BASE.plusMinutes(1));

            writeSnapshot(List.of(five, nine), 5, 9);

            assertThat(currentRank()).containsExactly(nine.id(), five.id());
        }

        @Test
        @DisplayName("should rank the earlier-started broadcast first when two broadcasts have the same viewer count")
        void ranksEarlierStartFirstOnTie() {
            LiveBroadcast later = goLive(BASE.plusMinutes(10));
            LiveBroadcast earlier = goLive(BASE);

            writeSnapshot(List.of(later, earlier), 5, 5);

            assertThat(currentRank()).containsExactly(earlier.id(), later.id());
        }

        @Test
        @DisplayName("should rank a live broadcast with 0 viewers last")
        void ranksZeroLast() {
            LiveBroadcast zero = goLive(BASE);
            LiveBroadcast one = goLive(BASE.plusMinutes(1));

            writeSnapshot(List.of(zero, one), 0, 1);

            assertThat(currentRank()).containsExactly(one.id(), zero.id());
        }

        @Test
        @DisplayName("should let the rank expire within 2 minutes after writing")
        void rankExpiresWithinTwoMinutes() {
            long snapshot = writeSnapshot(List.of(goLive(BASE)), 1);

            assertThat(redis.getExpire(rankKey(snapshot))).isBetween(1L, 120L);
        }

        @Test
        @DisplayName("should keep the rank for close to 2 minutes after writing")
        void keepsRankForCloseToTwoMinutes() {
            long snapshot = writeSnapshot(List.of(goLive(BASE)), 1);

            assertThat(redis.getExpire(rankKey(snapshot))).isBetween(110L, 120L);
        }
    }

    @Nested
    @DisplayName("GET /api/broadcasts")
    class GetBroadcasts {

        @Test
        @DisplayName("should return each snapshot-ranked broadcast once with its ordered tags")
        void ranksTaggedBroadcasts() throws Exception {
            LiveBroadcast untagged = goLive(BASE);
            LiveBroadcast tagged = goLive(BASE.plusMinutes(1));
            long snapshot = writeSnapshot(List.of(untagged, tagged), 1, 2);
            String query = "?snapshot=" + snapshot;
            assertTags(list(query).path("items").path(1), "[]");
            insertTags(tagged);

            JsonNode body = list(query);
            assertThat(body.path("snapshot").longValue()).isEqualTo(snapshot);
            assertThat(idsOf(body)).containsExactly(tagged.id(), untagged.id());
            assertTags(body.path("items").path(0), "[\"솔로\",\"롤\",\"랭크\"]");
            assertTags(body.path("items").path(1), "[]");
        }

        @Test
        @DisplayName("should return each start-ordered broadcast once with its ordered tags")
        void startsTaggedBroadcasts() throws Exception {
            LiveBroadcast untagged = goLive(BASE);
            LiveBroadcast tagged = goLive(BASE.plusMinutes(1));
            assertTags(list("").path("items").path(0), "[]");
            insertTags(tagged);

            JsonNode body = list("");
            assertThat(body.path("snapshot").isNull()).isTrue();
            assertThat(idsOf(body)).containsExactly(untagged.id(), tagged.id());
            assertTags(body.path("items").path(0), "[]");
            assertTags(body.path("items").path(1), "[\"솔로\",\"롤\",\"랭크\"]");
        }

        private void assertTags(JsonNode item, String expected) throws Exception {
            assertThat(item.path("tags")).isEqualTo(objectMapper.readTree(expected));
        }

        private void insertTags(LiveBroadcast broadcast) {
            String sql = "INSERT INTO channel_tag (channel_id, sort_order, name) VALUES (?, ?, ?)";
            jdbcTemplate.update(sql, broadcast.channelId(), 2, "롤");
            jdbcTemplate.update(sql, broadcast.channelId(), 3, "랭크");
            jdbcTemplate.update(sql, broadcast.channelId(), 1, "솔로");
        }

        private void assertCategory(JsonNode items, int index, LiveBroadcast broadcast, String expected)
                throws Exception {
            JsonNode item = items.get(index);
            assertThat(item.path("broadcastId").longValue()).isEqualTo(broadcast.id());
            assertThat(item.get("category")).isEqualTo(objectMapper.readTree(expected));
        }

        private void categorize(LiveBroadcast broadcast) {
            jdbcTemplate.update("UPDATE channel SET category_id = 1 WHERE id = ?", broadcast.channelId());
        }

        @Test
        @DisplayName("should return both broadcasts and their categories when a viewer snapshot is live")
        void listsCategoriesFromSnapshot() throws Exception {
            LiveBroadcast uncategorized = goLive(BASE);
            LiveBroadcast categorized = goLive(BASE.plusMinutes(1));
            long snapshot = writeSnapshot(List.of(uncategorized, categorized), 1, 2);
            String query = "?snapshot=" + snapshot;
            assertCategory(list(query).get("items"), 1, uncategorized, "null");
            categorize(categorized);

            JsonNode body = list(query);

            assertThat(body.path("snapshot").longValue()).isEqualTo(snapshot);
            assertThat(idsOf(body)).containsExactly(categorized.id(), uncategorized.id());
            assertCategory(body.get("items"), 0, categorized, "{\"id\":1,\"name\":\"리그 오브 레전드\"}");
            assertCategory(body.get("items"), 1, uncategorized, "null");
        }

        @Test
        @DisplayName("should return both broadcasts and their categories in start order when no snapshot is live")
        void listsCategoriesByStart() throws Exception {
            LiveBroadcast uncategorized = goLive(BASE);
            LiveBroadcast categorized = goLive(BASE.plusMinutes(1));
            assertCategory(list("").get("items"), 0, uncategorized, "null");
            categorize(categorized);

            JsonNode body = list("");

            assertThat(body.path("snapshot").isNull()).isTrue();
            assertThat(idsOf(body)).containsExactly(uncategorized.id(), categorized.id());
            assertCategory(body.get("items"), 0, uncategorized, "null");
            assertCategory(body.get("items"), 1, categorized, "{\"id\":1,\"name\":\"리그 오브 레전드\"}");
        }

        @Test
        @DisplayName("should list 9, X, Y when the viewers are 9, 5, 5 and X started before Y")
        void listsByViewersThenStart() throws Exception {
            LiveBroadcast nine = goLive(BASE.plusMinutes(20));
            LiveBroadcast x = goLive(BASE);
            LiveBroadcast y = goLive(BASE.plusMinutes(10));
            writeSnapshot(List.of(y, nine, x), 5, 9, 5);

            assertThat(idsOf(list(""))).containsExactly(nine.id(), x.id(), y.id());
        }

        @Test
        @DisplayName("should include a live broadcast with 0 viewers at the end")
        void includesZeroViewersAtEnd() throws Exception {
            LiveBroadcast zero = goLive(BASE);
            LiveBroadcast three = goLive(BASE.plusMinutes(1));
            writeSnapshot(List.of(zero, three), 0, 3);

            assertThat(idsOf(list(""))).containsExactly(three.id(), zero.id());
        }

        @Test
        @DisplayName("should return 20 with hasMore true and then 5 with hasMore false for 25 live broadcasts with the same snapshot")
        void pagesTwentyThenFive() throws Exception {
            List<LiveBroadcast> live = goLive(25);
            long[] viewers = new long[25];
            for (int i = 0; i < 25; i++) {
                viewers[i] = 25 - i;
            }
            long snapshot = writeSnapshot(live, viewers);

            JsonNode first = list("");
            JsonNode second = list("?snapshot=" + first.get("snapshot").asLong() + "&offset=20");

            assertThat(List.of(first.get("snapshot").asLong(), first.get("items").size(), first.get("hasMore").asBoolean(),
                    second.get("items").size(), second.get("hasMore").asBoolean()))
                    .containsExactly(snapshot, 20, true, 5, false);
        }

        @Test
        @DisplayName("should return no duplicates or gaps across two batches when a new snapshot reorders the broadcasts in between")
        void sameSnapshotHasNoDuplicatesOrGaps() throws Exception {
            List<LiveBroadcast> live = goLive(25);
            long[] descending = new long[25];
            long[] ascending = new long[25];
            for (int i = 0; i < 25; i++) {
                descending[i] = 25 - i;
                ascending[i] = i + 1;
            }
            writeSnapshot(live, descending);
            JsonNode first = list("");
            writeSnapshot(live, ascending);

            JsonNode second = list("?snapshot=" + first.get("snapshot").asLong() + "&offset=20");

            List<Long> both = new ArrayList<>(idsOf(first));
            both.addAll(idsOf(second));
            assertThat(both).containsExactlyInAnyOrderElementsOf(idsOf(live));
        }

        @Test
        @DisplayName("should leave out a broadcast that ended after the snapshot was made")
        void leavesOutEnded() throws Exception {
            List<LiveBroadcast> live = goLive(3);
            writeSnapshot(live, 3, 2, 1);
            jdbcTemplate.update("UPDATE broadcast SET ended_at = SYSTIMESTAMP WHERE id = ?", live.get(1).id());

            assertThat(idsOf(list(""))).containsExactly(live.get(0).id(), live.get(2).id());
        }

        @Test
        @DisplayName("should answer without login")
        void answersWithoutLogin() throws Exception {
            writeSnapshot(goLive(1), 1);

            assertThat(mockMvc.perform(get("/api/broadcasts")).andReturn().getResponse().getStatus()).isEqualTo(200);
        }

        @Test
        @DisplayName("should return the current snapshot's first batch and number when the requested snapshot has expired")
        void expiredSnapshotGivesCurrentFirstBatch() throws Exception {
            List<LiveBroadcast> live = goLive(25);
            long[] descending = new long[25];
            long[] ascending = new long[25];
            for (int i = 0; i < 25; i++) {
                descending[i] = 25 - i;
                ascending[i] = i + 1;
            }
            long old = writeSnapshot(live, descending);
            long current = writeSnapshot(live, ascending);
            expire(old);

            JsonNode body = list("?snapshot=" + old + "&offset=20");

            List<Long> expected = new ArrayList<>(idsOf(live).reversed().subList(0, 20));
            assertThat(List.of(body.get("snapshot").asLong(), idsOf(body))).containsExactly(current, expected);
        }

        @Test
        @DisplayName("should list live broadcasts by start time without viewerCount when the current snapshot is more than 2 minutes old")
        void fallsBackWhenSnapshotIsStale() throws Exception {
            LiveBroadcast later = goLive(BASE.plusMinutes(5));
            LiveBroadcast earlier = goLive(BASE);
            long snapshot = writeSnapshot(List.of(later, earlier), 9, 1);
            expire(snapshot);

            JsonNode body = list("");

            boolean anyViewerCount = StreamSupport.stream(body.get("items").spliterator(), false)
                    .anyMatch(item -> item.has("viewerCount"));
            assertThat(List.of(body.get("snapshot").isNull(), idsOf(body), anyViewerCount))
                    .containsExactly(true, List.of(earlier.id(), later.id()), false);
        }

        @Test
        @DisplayName("should fall back to the current snapshot when a paused round expires, a second round publishes, and the rejected snapshot is requested after the paused round resumes")
        void rejectsRankFromExpiredRound() throws Exception {
            LiveBroadcast broadcast = goLive(BASE);
            String expiredOwner = "paused-round";
            CountDownLatch roundPaused = new CountDownLatch(1);
            CountDownLatch allowRoundToResume = new CountDownLatch(1);
            ExecutorService executor = Executors.newSingleThreadExecutor();

            try {
                Future<Boolean> rejectedRound = executor.submit(() -> {
                    assertThat(viewerSnapshot.tryLock(expiredOwner)).isTrue();
                    roundPaused.countDown();
                    assertThat(allowRoundToResume.await(10, TimeUnit.SECONDS)).isTrue();
                    return viewerSnapshot.write(expiredOwner, List.of(broadcast), Map.of(broadcast.id(), 1L), Map.of());
                });
                assertThat(roundPaused.await(5, TimeUnit.SECONDS)).isTrue();
                assertThat(redis.getExpire(ViewerSnapshot.LOCK_KEY, TimeUnit.MILLISECONDS)).isPositive();
                await().atMost(Duration.ofSeconds(6)).pollInterval(Duration.ofMillis(25))
                        .until(() -> !redis.hasKey(ViewerSnapshot.LOCK_KEY));

                long current = writeSnapshot(List.of(broadcast), 2);
                assertThat(rejectedRound.isDone()).isFalse();

                allowRoundToResume.countDown();
                assertThat(rejectedRound.get(5, TimeUnit.SECONDS)).isFalse();
                long rejected = Long.parseLong(redis.opsForValue().get("viewers:seq"));
                assertThat(rejected).isGreaterThan(current);
                JsonNode response = list("?snapshot=" + rejected);
                long served = response.path("snapshot").asLong();
                long count = response.path("items").path(0).path("viewerCount").asLong();
                System.out.printf("Rejected rank: current=%d, rejected=%d, served=%d, count=%d, leaked=%d%n",
                        current, rejected, served, count, served == rejected ? 1 : 0);

                assertThat(List.of(served, count)).containsExactly(current, 2L);
            } finally {
                allowRoundToResume.countDown();
                executor.shutdownNow();
            }
        }

        @Test
        @DisplayName("should answer 400 INVALID_INPUT when snapshot is not a number")
        void rejectsNonNumericSnapshot() throws Exception {
            MockHttpServletResponse response = mockMvc.perform(get("/api/broadcasts?snapshot=abc")).andReturn()
                    .getResponse();

            assertThat(List.of(response.getStatus(), objectMapper.readTree(response.getContentAsString()).get("code").asText()))
                    .containsExactly(400, "INVALID_INPUT");
        }
    }
}
