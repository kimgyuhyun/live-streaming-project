package com.livestream.video;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.hamcrest.Matchers.contains;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.mockito.Mockito.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.livestream.TestcontainersConfiguration;
import com.livestream.UniqueSuffix;
import com.livestream.member.LoginMember;
import com.livestream.member.MemberService;
import com.livestream.member.Role;
import com.livestream.member.SignUpRequest;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.stream.LongStream;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.dao.CannotAcquireLockException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.data.redis.RedisConnectionFailureException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.transaction.support.TransactionTemplate;

@SpringBootTest
@AutoConfigureMockMvc
@Import(TestcontainersConfiguration.class)
class VideoDiscoveryTest {
    private static final String BROWSER = "abcdefghijklmnopqrstuv";
    private static final String OTHER = "0123456789abcdefghij_-";
    private static final String HISTORY = "/api/me/watch-history";
    @Autowired JdbcTemplate db;
    @Autowired MockMvc mvc;
    @Autowired MemberService members;
    @Autowired VideoViewService views;
    @Autowired WatchHistoryService history;
    @Autowired VideoCleanup cleanup;
    @Autowired VideoMapper mapper;
    @Autowired TransactionTemplate tx;
    @MockitoSpyBean Clock clock;
    @MockitoSpyBean StringRedisTemplate redis;
    @MockitoBean VideoStore store;
    private long owner;
    private long viewer;
    private long channel;
    private long id;

    @BeforeEach
    void setup() {
        owner = member();
        viewer = member();
        channel = channel(owner);
        id = video(channel, 1, 2, 0);
        when(store.signGet(anyString())).thenReturn(new SignedUrl("https://example.test/video", Instant.now()));
    }

    @AfterEach
    void clean() {
        db.update("DELETE FROM watch_history WHERE member_id IN (?,?)", owner, viewer);
        db.update("DELETE FROM follow WHERE member_id=?", viewer);
        db.update("DELETE FROM video WHERE channel_id IN (SELECT id FROM channel WHERE member_id IN (?,?))", owner, viewer);
        db.update("DELETE FROM channel WHERE member_id IN (?,?)", owner, viewer);
        var keys = redis.keys("video:view:*");
        if (!keys.isEmpty()) redis.delete(keys);
    }

    private long member() {
        return members.signUp(new SignUpRequest("v" + UniqueSuffix.next() + "@example.com",
                "abcd1234", "영상" + UniqueSuffix.next())).id();
    }

    private long channel(long member) {
        db.update("INSERT INTO channel(member_id,name,title) VALUES(?,?,'채널')", member, "영상" + UniqueSuffix.next());
        return db.queryForObject("SELECT id FROM channel WHERE member_id=?", Long.class, member);
    }

    private long video(long channelId, int visible, int category, int count) {
        String name = UUID.randomUUID().toString();
        db.update("""
                INSERT INTO video(channel_id,kind,status,title,object_name,duration_seconds,is_public,published_at,category_id,views)
                VALUES(?,'UPLOAD','READY','영상',?,600,?,TIMESTAMP '2026-01-01 00:00:00',?,?)
                """, channelId, name, visible, category, count);
        return db.queryForObject("SELECT id FROM video WHERE object_name=?", Long.class, name);
    }

    private void visibility(int visible) {
        db.update("UPDATE video SET is_public=? WHERE id=?", visible, id);
    }

    private long count() {
        return db.queryForObject("SELECT views FROM video WHERE id=?", Long.class, id);
    }

    private MockHttpServletRequestBuilder as(MockHttpServletRequestBuilder request, long member) {
        return request.with(authentication(UsernamePasswordAuthenticationToken.authenticated(
                new LoginMember(member, Role.MEMBER), null, List.of())));
    }

    private MockHttpServletRequestBuilder write(MockHttpServletRequestBuilder request) {
        return request.header("Origin", "http://localhost:8000").contentType("application/json");
    }

    private MockHttpServletRequestBuilder view(String browser) {
        return write(post("/api/videos/" + id + "/views")).content("{\"browserId\":\"" + browser + "\"}");
    }

    private MockHttpServletRequestBuilder position(int seconds) {
        return write(put(HISTORY + "/" + id)).content("{\"positionSeconds\":" + seconds + "}");
    }

    private void together(Runnable first, Runnable second) throws Exception {
        var gate = new CyclicBarrier(2);
        try (var pool = Executors.newFixedThreadPool(2)) {
            var jobs = List.of(first, second).stream().map(job -> pool.submit(() -> {
                gate.await(5, TimeUnit.SECONDS);
                job.run();
                return null;
            })).toList();
            for (var job : jobs) job.get(15, TimeUnit.SECONDS);
        }
    }

    @Nested
    class Record {
        @Test
        @DisplayName("should add exactly three views within one minute when one member starts three times across devices and two guests each start once")
        void countsPeople() throws Exception {
            for (String browser : List.of(BROWSER, OTHER, BROWSER)) {
                mvc.perform(as(view(browser), viewer)).andExpect(status().isNoContent());
            }
            for (String browser : List.of(BROWSER, OTHER)) mvc.perform(view(browser)).andExpect(status().isNoContent());
            views.flush();
            assertThat(count()).isEqualTo(3);
        }

        @Test
        @DisplayName("should return 204 without counting when the owner plays a public or private video")
        void ownerExcluded() throws Exception {
            for (int visible : List.of(1, 0)) {
                visibility(visible);
                mvc.perform(as(view(BROWSER), owner)).andExpect(status().isNoContent());
            }
            views.flush();
            assertThat(count()).isZero();
        }

        @Test
        @DisplayName("should retain only video specific digests through second 86399 then expire and count again at 86400 when a member or guest replays")
        void expires() throws Exception {
            long other = video(channel, 1, 2, 0);
            for (long videoId : List.of(id, other)) {
                views.record(videoId, viewer, BROWSER);
                views.record(videoId, null, BROWSER);
            }
            var first = redis.keys("video:view:" + id + ":*");
            var second = redis.keys("video:view:" + other + ":*");
            assertThat(first).hasSize(2).allMatch(key -> key.matches("video:view:" + id + ":[0-9a-f]{64}"));
            assertThat(second).hasSize(2);
            assertThat(first.stream().map(key -> key.substring(key.lastIndexOf(':') + 1)))
                    .doesNotContainAnyElementsOf(second.stream().map(key -> key.substring(key.lastIndexOf(':') + 1)).toList());
            for (String key : first) {
                assertThat(redis.getExpire(key, TimeUnit.MILLISECONDS)).isBetween(86399000L, 86400000L);
            }
            // Redis의 실제 만료 시계에서 86399초를 앞당겨 마지막 1초만 기다린다.
            for (String key : first) redis.expire(key, 1, TimeUnit.SECONDS);
            views.record(id, viewer, BROWSER);
            views.record(id, null, BROWSER);
            org.awaitility.Awaitility.await().atMost(java.time.Duration.ofSeconds(4))
                    .until(() -> redis.keys("video:view:" + id + ":*").isEmpty());
            views.record(id, viewer, BROWSER);
            views.record(id, null, BROWSER);
            views.flush();
            assertThat(count()).isEqualTo(4);
        }

        @Test
        @DisplayName("should accept a valid twenty two character browser number when a guest starts playback")
        void validBrowser() throws Exception {
            mvc.perform(view(OTHER)).andExpect(status().isNoContent());
            views.flush();
            assertThat(count()).isEqualTo(1);
        }

        @Test
        @DisplayName("should return 404 VIDEO_NOT_FOUND when the caller cannot watch the video")
        void cannotWatch() throws Exception {
            visibility(0);
            mvc.perform(as(view(BROWSER), viewer)).andExpect(status().isNotFound())
                    .andExpect(jsonPath("$.code").value("VIDEO_NOT_FOUND"));
            views.flush();
            assertThat(count()).isZero();
        }

        @Test
        @DisplayName("should return 400 when the browser number is missing or has 21 or 23 characters or illegal symbols")
        void invalidBrowser() throws Exception {
            for (String body : List.of("{}", "{\"browserId\":\"123456789012345678901\"}",
                    "{\"browserId\":\"12345678901234567890123\"}", "{\"browserId\":\"123456789012345678901!\"}")) {
                mvc.perform(view(BROWSER).content(body)).andExpect(status().isBadRequest())
                        .andExpect(jsonPath("$.code").value("INVALID_INPUT"));
            }
        }

        @Test
        @DisplayName("should return 204 without stopping playback when Redis is unavailable")
        void redisUnavailable() throws Exception {
            doThrow(new RedisConnectionFailureException("offline")).when(redis)
                    .execute(any(RedisScript.class), anyList(), any(Object[].class));
            mvc.perform(view(BROWSER)).andExpect(status().isNoContent());
            assertThat(count()).isZero();
        }
    }

    @Nested
    class Flush {
        @Test
        @DisplayName("should drain the next minute when the previous lock was acquired late and both apps enter the next minute on time")
        void nextMinute() throws Exception {
            doReturn(Instant.parse("2026-01-01T00:00:59Z")).when(clock).instant();
            views.record(id, viewer, BROWSER);
            views.flush();
            assertThat(count()).isEqualTo(1);
            views.record(id, null, OTHER);
            doReturn(Instant.parse("2026-01-01T00:01:00Z")).when(clock).instant();
            together(views::flush, views::flush);
            assertThat(count()).isEqualTo(2);
        }

        @Test
        @DisplayName("should leave the next batch pending when a second drain runs in the same minute and apply each batch exactly once")
        void sameMinute() {
            doReturn(Instant.parse("2026-01-01T00:00:00Z")).when(clock).instant();
            views.record(id, viewer, BROWSER);
            views.flush();
            views.record(id, null, OTHER);
            doReturn(Instant.parse("2026-01-01T00:00:59Z")).when(clock).instant();
            views.flush();
            assertThat(count()).isEqualTo(1);
            redis.delete(redis.keys("video:view:flush*"));
            doReturn(Instant.parse("2026-01-01T00:01:00Z")).when(clock).instant();
            views.flush();
            assertThat(count()).isEqualTo(2);
        }

        @Test
        @DisplayName("should apply the accumulated delta only once when both apps drain the same minute concurrently")
        void onlyOnce() throws Exception {
            views.record(id, viewer, BROWSER);
            views.record(id, null, OTHER);
            together(views::flush, views::flush);
            assertThat(count()).isEqualTo(2);
        }
    }

    @Nested
    class Channel {
        @Test
        @DisplayName("should return the most viewed first then the most recently published on ties when publication dates run opposite to ids")
        void popular() throws Exception {
            long older = video(channel, 1, 2, 5);
            long mostViewed = video(channel, 1, 2, 6);
            db.update("UPDATE video SET views=5, published_at=TIMESTAMP '2026-01-02 00:00:00' WHERE id=?", id);
            mvc.perform(get("/api/channels/" + channel + "/videos?sort=popular"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.items[*].id").value(contains(
                            Math.toIntExact(mostViewed), Math.toIntExact(id), Math.toIntExact(older))));
        }
    }

    @Nested
    class All {
        @Test
        @DisplayName("should return twenty then one unique public videos with stable ties when twenty one videos share the same timestamp")
        void stableOrder() throws Exception {
            // JSONPath는 작은 정수 ID를 Integer로 읽는다.
            int id = Math.toIntExact(VideoDiscoveryTest.this.id);
            var ids = LongStream.concat(LongStream.of(id), LongStream.range(0, 20).map(i -> video(channel, 1, 2, 0)))
                    .mapToInt(Math::toIntExact).boxed().toList().reversed();
            video(channel, 0, 2, 90);
            db.update("INSERT INTO follow(member_id,channel_id) VALUES(?,?)", viewer, channel);
            long unfollowed = video(channel(viewer), 1, 3, 20);
            mvc.perform(get("/api/videos?categoryId=2")).andExpect(status().isOk())
                    .andExpect(jsonPath("$.items[*].id").value(contains(ids.subList(0, 20).toArray(Integer[]::new)))).andExpect(jsonPath("$.hasMore").value(true));
            mvc.perform(get("/api/videos?categoryId=2&offset=20")).andExpect(status().isOk())
                    .andExpect(jsonPath("$.items[*].id").value(contains(id))).andExpect(jsonPath("$.hasMore").value(false));
            mvc.perform(get("/api/videos?sort=popular")).andExpect(status().isOk())
                    .andExpect(jsonPath("$.items[0].id").value(unfollowed));
            mvc.perform(as(get("/api/me/following/videos"), viewer)).andExpect(status().isOk())
                    .andExpect(jsonPath("$.items[*].id").value(contains(ids.subList(0, 20).toArray(Integer[]::new))));
        }
    }

    @Nested
    class Following {
        @Test
        @DisplayName("should return 401 when a guest requests followed videos")
        void guest() throws Exception {
            for (var request : List.of(get(HISTORY), position(180), write(delete(HISTORY + "/" + id)), write(delete(HISTORY)))) {
                mvc.perform(request).andExpect(status().isUnauthorized()).andExpect(jsonPath("$.code").value("UNAUTHENTICATED"));
            }
            mvc.perform(get("/api/me/following/videos")).andExpect(status().isUnauthorized())
                    .andExpect(jsonPath("$.code").value("UNAUTHENTICATED"));
            mvc.perform(as(get("/api/me/following/videos"), viewer)).andExpect(status().isOk())
                    .andExpect(jsonPath("$.items").isEmpty());
        }
    }

    private int resume(long member) throws Exception {
        var result = mvc.perform(as(get("/api/videos/" + id), member)).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        return com.jayway.jsonpath.JsonPath.read(result, "$.resumeSeconds");
    }

    private List<Long> ids() {
        return history.list(viewer, 0).items().stream().map(item -> item.video().id()).toList();
    }

    private List<Long> stored() {
        return db.queryForList("SELECT video_id FROM watch_history WHERE member_id=? ORDER BY watched_at DESC, video_id DESC",
                Long.class, viewer);
    }

    private void fill(int size) {
        for (int i = 0; i < size; i++) history.save(viewer, video(channel, 1, 2, 0), i);
    }

    @Nested
    class Save {
        @Test
        @DisplayName("should preserve the second members position when the session switches in another tab before the first players timer fires with its original member still cached")
        void switchedSession() throws Exception {
            history.save(owner, id, 60);
            mvc.perform(as(position(210).header("X-Member-Id", viewer), owner))
                    .andExpect(status().isForbidden());
            assertThat(resume(owner)).isEqualTo(60);
            assertThat(stored()).isEmpty();
        }

        @Test
        @DisplayName("should block a second save for a distinct video until the first transaction releases the member row at the history limit")
        void locksMember() throws Exception {
            fill(99);
            long second = video(channel, 1, 2, 0);
            try (var pool = Executors.newSingleThreadExecutor()) {
                tx.executeWithoutResult(status -> {
                    history.save(viewer, id, 10);
                    var blocked = pool.submit(() -> assertThatThrownBy(() -> history.save(viewer, second, 20))
                            .isInstanceOf(CannotAcquireLockException.class)
                            .hasMessageContaining("ORA-00054"));
                    assertDoesNotThrow(() -> { blocked.get(10, TimeUnit.SECONDS); });
                });
            }
            history.save(viewer, second, 20);
            assertThat(stored()).hasSize(100).contains(id, second);
        }

        @Test
        @DisplayName("should reject a duplicate member and video pair on direct insert with pk_watch_history")
        void duplicatePair() {
            history.save(viewer, id, 10);
            assertThatThrownBy(() -> db.update(
                    "INSERT INTO watch_history(member_id,video_id,position_seconds) VALUES(?,?,20)", viewer, id))
                    .isInstanceOf(DuplicateKeyException.class)
                    .hasMessageContaining("PK_WATCH_HISTORY");
        }

        @Test
        @DisplayName("should move the existing video to the front without duplicates when two devices save the same video in sequence")
        void movesToFront() throws Exception {
            long second = video(channel, 1, 2, 0);
            history.save(viewer, id, 10);
            history.save(viewer, second, 15);
            history.save(viewer, id, 180);
            assertThat(ids()).containsExactly(id, second);
            assertThat(resume(viewer)).isEqualTo(180);
        }

        @Test
        @DisplayName("should keep owner playback in history without counting a view when the channel owner watches")
        void owner() throws Exception {
            visibility(0);
            mvc.perform(as(view(BROWSER), owner)).andExpect(status().isNoContent());
            mvc.perform(as(position(180), owner)).andExpect(status().isNoContent());
            views.flush();
            assertThat(count()).isZero();
            assertThat(resume(owner)).isEqualTo(180);
            visibility(1);
            assertThat(history.list(owner, 0).items()).extracting(HistoryItem::positionSeconds).containsExactly(180);
        }

        @Test
        @DisplayName("should keep all one hundred then evict only the oldest including hidden records when item one hundred and one arrives")
        void evictsHidden() throws Exception {
            history.save(viewer, id, 30);
            visibility(0);
            fill(99);
            var before = stored();
            assertThat(before).hasSize(100).endsWith(id);
            long newest = video(channel, 1, 2, 0);
            history.save(viewer, newest, 40);
            assertThat(stored()).hasSize(100).startsWith(newest).doesNotContain(id)
                    .containsAll(before.subList(0, 99));
        }

        @Test
        @DisplayName("should accept zero and 600 and clamp 601 and 700 to 600 when duration is 600 seconds")
        void clamps() throws Exception {
            history.save(viewer, id, 589);
            assertThat(resume(viewer)).isEqualTo(589);
            history.save(viewer, id, 590);
            assertThat(resume(viewer)).isZero();
            mvc.perform(as(get(HISTORY), viewer)).andExpect(status().isOk())
                    .andExpect(jsonPath("$.items[0].positionSeconds").value(590))
                    .andExpect(jsonPath("$.items[0].id").value(id))
                    .andExpect(jsonPath("$.items[0].watchedAt").isString());
            mvc.perform(get("/api/videos/" + id)).andExpect(jsonPath("$.resumeSeconds").value(0));
            for (int seconds : List.of(0, 600, 601, 700)) {
                mvc.perform(as(position(seconds), viewer)).andExpect(status().isNoContent());
                assertThat(history.list(viewer, 0).items()).extracting(HistoryItem::positionSeconds)
                        .containsExactly(seconds == 0 ? 0 : 600);
            }
        }

        @Test
        @DisplayName("should preserve at most one hundred records and one row per video when concurrent saves meet at the history limit")
        void concurrent() throws Exception {
            fill(99);
            together(() -> history.save(viewer, id, 10), () -> history.save(viewer, id, 20));
            assertThat(stored()).hasSize(100).doesNotHaveDuplicates().contains(id);
            long next = video(channel, 1, 2, 0);
            long last = video(channel, 1, 2, 0);
            together(() -> history.save(viewer, next, 50), () -> history.save(viewer, last, 60));
            assertThat(stored()).hasSize(100).doesNotHaveDuplicates().contains(next, last);
        }

        @Test
        @DisplayName("should reject minus one with 400 and inaccessible videos with 404 when a member submits a position")
        void rejects() throws Exception {
            mvc.perform(as(position(-1), viewer)).andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.code").value("INVALID_INPUT"));
            visibility(0);
            mvc.perform(as(position(12), viewer)).andExpect(status().isNotFound())
                    .andExpect(jsonPath("$.code").value("VIDEO_NOT_FOUND"));
            assertThat(history.list(viewer, 0).items()).isEmpty();
        }
    }

    @Nested
    class ListHistory {
        @Test
        @DisplayName("should hide a private video then restore its position when visibility toggles off and on")
        void restores() throws Exception {
            history.save(viewer, id, 180);
            visibility(0);
            assertThat(ids()).isEmpty();
            visibility(1);
            assertThat(ids()).containsExactly(id);
            assertThat(history.list(viewer, 0).items().getFirst().positionSeconds()).isEqualTo(180);
        }

        @Test
        @DisplayName("should return only visible items in pages of twenty when twenty one visible records surround a private record")
        void pages() throws Exception {
            history.save(viewer, id, 10);
            long hidden = video(channel, 1, 2, 0);
            history.save(viewer, hidden, 11);
            fill(20);
            db.update("UPDATE video SET is_public=0 WHERE id=?", hidden);
            var first = history.list(viewer, 0);
            assertThat(first.hasMore()).isTrue();
            assertThat(ids()).hasSize(20).doesNotContain(hidden, id).doesNotHaveDuplicates();
            var second = history.list(viewer, 20);
            assertThat(second.hasMore()).isFalse();
            assertThat(second.items()).extracting(item -> item.video().id()).containsExactly(id);
        }


    }


    @Nested
    class Delete {
        @Test
        @DisplayName("should reject direct video deletion with fk_watch_history_video while either members history remains")
        void protectedByHistory() {
            history.save(viewer, id, 10);
            history.save(owner, id, 20);
            for (long member : List.of(viewer, owner)) {
                assertThatThrownBy(() -> db.update("DELETE FROM video WHERE id=?", id))
                        .isInstanceOf(DataIntegrityViolationException.class)
                        .hasMessageContaining("FK_WATCH_HISTORY_VIDEO");
                history.remove(member, id);
            }
        }

        @Test
        @DisplayName("should erase all related history before removing the video when deletion finishes")
        void removesHistory() throws Exception {
            history.save(viewer, id, 200);
            history.save(owner, id, 23);
            db.update("UPDATE video SET status='DELETING',claim_token='test',attempts=1 WHERE id=?", id);
            var claim = new Claim(id, "test", Instant.now().plusSeconds(300));
            cleanup.delete(claim, mapper.deletion(claim).orElseThrow());
            assertThat(db.queryForObject("SELECT COUNT(*) FROM video WHERE id=?", Integer.class, id)).isZero();
            assertThat(stored()).isEmpty();
            assertThat(db.queryForObject("SELECT COUNT(*) FROM watch_history WHERE video_id=?", Integer.class, id)).isZero();
        }
    }

    @Nested
    class Remove {
        @Test
        @DisplayName("should erase only the callers one position then all remaining positions and restart playback when two members share the same videos")
        void onlyMine() throws Exception {
            long second = video(channel, 1, 2, 0);
            for (long member : List.of(viewer, owner)) {
                history.save(member, id, 123);
                history.save(member, second, 46);
            }
            mvc.perform(as(write(delete(HISTORY + "/" + id)), viewer)).andExpect(status().isNoContent());
            assertThat(ids()).containsExactly(second);
            assertThat(resume(viewer)).isZero();
            assertThat(resume(owner)).isEqualTo(123);
            mvc.perform(as(write(delete(HISTORY)), viewer)).andExpect(status().isNoContent());
            assertThat(ids()).isEmpty();
            assertThat(history.list(owner, 0).items()).hasSize(2);
        }
    }

    @Nested
    class Clear {
        @Test
        @DisplayName("should return 204 for both deletes when the record or entire history is already absent")
        void absent() throws Exception {
            mvc.perform(as(write(delete(HISTORY + "/" + id)), viewer)).andExpect(status().isNoContent());
            mvc.perform(as(write(delete(HISTORY)), viewer)).andExpect(status().isNoContent());
            assertThat(ids()).isEmpty();
        }
    }
}
