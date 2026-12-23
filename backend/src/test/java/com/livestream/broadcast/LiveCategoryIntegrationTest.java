package com.livestream.broadcast;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.livestream.TestcontainersConfiguration;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ThreadLocalRandom;
import java.util.stream.Collectors;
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
import org.springframework.test.json.JsonCompareMode;
import org.springframework.test.web.servlet.MockMvc;

// 판은 viewerSnapshot.write를 직접 불러 만든다(BroadcastListIntegrationTest와 같은 방식).
// 조회가 진행 중 방송 전부를 읽으므로 매 테스트 앞에서 다른 테스트가 남긴 진행 중 방송을 모두 끝낸다
@SpringBootTest
@AutoConfigureMockMvc
@Import(TestcontainersConfiguration.class)
class LiveCategoryIntegrationTest {

    // V16 마이그레이션의 카테고리 ID
    private static final long MUSIC = 44;
    private static final long DRAWING = 46;
    private static final long STUDY = 50;

    @Autowired
    private MockMvc mockMvc;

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

    // 새 채널에서 진행 중 방송을 하나 넣는다. categoryId가 null이면 카테고리를 정하지 않은 방송
    private LiveBroadcast goLive(Long categoryId) {
        String name = "c" + ThreadLocalRandom.current().nextInt(100_000_000, 1_000_000_000);
        jdbcTemplate.update("INSERT INTO member (email, password_hash, nickname, role) VALUES (?, 'x', ?, 'STREAMER')",
                name + "@example.com", name);
        long memberId = jdbcTemplate.queryForObject("SELECT id FROM member WHERE nickname = ?", Long.class, name);
        jdbcTemplate.update("INSERT INTO channel (member_id, name, category_id) VALUES (?, ?, ?)", memberId, name,
                categoryId);
        long channelId = jdbcTemplate.queryForObject("SELECT id FROM channel WHERE member_id = ?", Long.class, memberId);
        jdbcTemplate.update("INSERT INTO broadcast (channel_id, started_at) VALUES (?, SYSTIMESTAMP)", channelId);
        long broadcastId = jdbcTemplate.queryForObject("SELECT id FROM broadcast WHERE channel_id = ?", Long.class,
                channelId);
        return new LiveBroadcast(broadcastId, channelId, LocalDateTime.of(2026, 12, 23, 10, 0));
    }

    private void writeSnapshot(Map<LiveBroadcast, Long> viewers) {
        String ownerToken = "live-category-test";
        assertThat(viewerSnapshot.tryLock(ownerToken)).isTrue();
        Map<Long, Long> counts = viewers.entrySet().stream()
                .collect(Collectors.toMap(entry -> entry.getKey().id(), Map.Entry::getValue));
        assertThat(viewerSnapshot.write(ownerToken, List.copyOf(viewers.keySet()), counts, Map.of())).isTrue();
    }

    // 비로그인으로 부른 응답이 이 JSON과 같다(순서와 필드까지)
    private void expectCategories(String json) throws Exception {
        mockMvc.perform(get("/api/broadcasts/categories"))
                .andExpect(status().isOk())
                .andExpect(content().json(json, JsonCompareMode.STRICT));
    }

    @Nested
    @DisplayName("GET /api/broadcasts/categories")
    class LiveCategories {

        @Test
        @DisplayName("should return only 음악 with 7 viewers and 2 broadcasts then 공부 with 3 viewers and 1 broadcast to a guest when an uncategorized broadcast with 10 viewers is also live")
        void returnsLiveCategories() throws Exception {
            writeSnapshot(Map.of(goLive(MUSIC), 7L, goLive(MUSIC), 0L, goLive(STUDY), 3L, goLive(null), 10L));

            expectCategories("""
                    [{"categoryId": 44, "name": "음악", "viewerCount": 7, "liveCount": 2},
                     {"categoryId": 50, "name": "공부", "viewerCount": 3, "liveCount": 1}]
                    """);
        }

        @Test
        @DisplayName("should leave out the ended and the newly started broadcast and count the moved one in 공부 when broadcasts change after the snapshot")
        void followsChangesAfterSnapshot() throws Exception {
            LiveBroadcast staying = goLive(MUSIC);
            LiveBroadcast ending = goLive(MUSIC);
            LiveBroadcast moving = goLive(MUSIC);
            LiveBroadcast studying = goLive(STUDY);
            writeSnapshot(Map.of(staying, 1L, ending, 20L, moving, 4L, studying, 2L));

            jdbcTemplate.update("UPDATE broadcast SET ended_at = SYSTIMESTAMP WHERE id = ?", ending.id());
            jdbcTemplate.update("UPDATE channel SET category_id = ? WHERE id = ?", STUDY, moving.channelId());
            goLive(MUSIC);
            goLive(DRAWING);

            expectCategories("""
                    [{"categoryId": 50, "name": "공부", "viewerCount": 6, "liveCount": 2},
                     {"categoryId": 44, "name": "음악", "viewerCount": 1, "liveCount": 1}]
                    """);
        }

        @Test
        @DisplayName("should return 200 without viewerCount ordered by live count then fixed order when no snapshot is alive")
        void fallsBackWithoutSnapshot() throws Exception {
            goLive(STUDY);
            goLive(MUSIC);
            goLive(DRAWING);
            goLive(DRAWING);

            expectCategories("""
                    [{"categoryId": 46, "name": "그림", "liveCount": 2},
                     {"categoryId": 44, "name": "음악", "liveCount": 1},
                     {"categoryId": 50, "name": "공부", "liveCount": 1}]
                    """);
        }

        @Test
        @DisplayName("should return 200 without viewerCount when viewers:current still points to a snapshot that has no keys")
        void fallsBackWhenCurrentPointsToMissingSnapshot() throws Exception {
            writeSnapshot(Map.of());
            assertThat(viewerSnapshot.currentSnapshot()).isPresent();
            goLive(MUSIC);

            expectCategories("""
                    [{"categoryId": 44, "name": "음악", "liveCount": 1}]
                    """);
        }
    }
}
