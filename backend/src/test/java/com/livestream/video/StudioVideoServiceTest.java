package com.livestream.video;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.livestream.TestcontainersConfiguration;
import com.livestream.UniqueSuffix;
import com.livestream.broadcast.BroadcastService;
import com.livestream.broadcast.MediaMtxClient;
import com.livestream.channel.StudioTermsService;
import com.livestream.member.LoginMember;
import com.livestream.member.MemberService;
import com.livestream.member.Role;
import com.livestream.member.SignUpRequest;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.util.FileSystemUtils;

@SpringBootTest(properties = "app.video.replay-bytes=100000")
@AutoConfigureMockMvc
@Import(TestcontainersConfiguration.class)
class StudioVideoServiceTest {
    @TempDir static Path root;

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry properties) {
        properties.add("app.video.recordings", () -> root.resolve("recordings"));
        properties.add("app.video.images", () -> root.resolve("images"));
    }

    @Autowired JdbcTemplate db;
    @Autowired MemberService members;
    @Autowired MockMvc mvc;
    @Autowired BroadcastService broadcasts;
    @Autowired RecordingService recordings;
    @Autowired StudioVideoService studio;
    @Autowired VideoQuotaService quota;
    @Autowired VideoCleanup cleanup;
    @Autowired VideoWorker worker;
    @MockitoBean MediaMtxClient media;
    @MockitoBean StudioTermsService terms;
    @MockitoBean VideoStore store;
    @MockitoBean Clock clock;
    @MockitoSpyBean VideoMapper mapper;
    @Autowired org.mybatis.spring.SqlSessionTemplate session;

    private static final String LIST = "/api/studio/videos";
    private static final String SETTING = "/api/studio/replay-setting";
    private static final String IMAGE = "abcdefghijklmnopqrstuv.jpg";
    private final List<Long> channels = new ArrayList<>();
    private final Map<String, Long> objects = new ConcurrentHashMap<>();
    private Instant now = Instant.parse("2026-01-01T12:00:00Z");
    private long owner;
    private long channel;
    private VideoTestFixtures fixtures;

    @BeforeEach
    void setup() throws Exception {
        fixtures = new VideoTestFixtures(db);
        when(clock.instant()).thenAnswer(call -> now);
        when(terms.hasAgreed(anyLong())).thenReturn(true);
        when(store.configured()).thenReturn(true);
        when(store.signGet(any())).thenReturn(new SignedUrl("https://example.com/test.mp4", now.plusSeconds(3600)));
        when(store.size(any())).thenAnswer(call -> objects.getOrDefault(call.getArgument(0), 0L));
        doAnswer(call -> {
            objects.remove(call.getArgument(0));
            return null;
        }).when(store).delete(any());
        doAnswer(call -> {
            long size = Files.size(call.getArgument(1));
            objects.put(call.getArgument(0), size);
            checkQuota();
            return null;
        }).when(store).put(any(), any());
        owner = register();
        channel = channel(owner);
        Files.createDirectories(root.resolve("images"));
        Files.createDirectories(root.resolve("recordings"));
    }

    @AfterEach
    void clear() throws Exception {
        fixtures.restore();
        for (long id : channels) {
            db.update("DELETE FROM chat_message WHERE video_id IN (SELECT id FROM video WHERE channel_id=?)", id);
            db.update("DELETE FROM video_tag WHERE video_id IN (SELECT id FROM video WHERE channel_id=?)", id);
            db.update("DELETE FROM video WHERE channel_id=?", id);
            db.update("UPDATE broadcast SET ended_at=SYSTIMESTAMP WHERE channel_id=? AND ended_at IS NULL", id);
        }
        FileSystemUtils.deleteRecursively(root.resolve("recordings"));
        FileSystemUtils.deleteRecursively(root.resolve("images"));
    }

    private long register() {
        String suffix = UniqueSuffix.next();
        return members.signUp(new SignUpRequest("v" + suffix + "@example.com", "abcd1234", "영상" + suffix)).id();
    }

    private long channel(long member) {
        db.update("INSERT INTO channel(member_id,name,title) VALUES(?,?,'원본')", member, "채널" + UniqueSuffix.next());
        long id = db.queryForObject("SELECT id FROM channel WHERE member_id=?", Long.class, member);
        channels.add(id);
        return id;
    }

    private long broadcast(long channelId, boolean live) {
        db.update("INSERT INTO broadcast(channel_id,replay_setting,started_at,ended_at) VALUES(?,'AUTO',?,?)",
                channelId, Timestamp.from(now.minusSeconds(120)), live ? null : Timestamp.from(now));
        return db.queryForObject("SELECT MAX(id) FROM broadcast WHERE channel_id=?", Long.class, channelId);
    }

    private long replay(long channelId, String status, long bytes) {
        long broadcast = broadcast(channelId, status.equals("RECORDING"));
        String key = "videos/" + String.format("%022d", broadcast) + ".mp4";
        db.update("""
                INSERT INTO video(channel_id,broadcast_id,kind,status,title,object_name,created_at,
                    processing_base_at,next_attempt_at,size_bytes,is_public,published_at,duration_seconds,views)
                VALUES(?,?,'REPLAY',?,'원본',?,?,?,?,?,?,?,?,?)
                """, channelId, broadcast, status, key, Timestamp.from(now), Timestamp.from(now), Timestamp.from(now),
                bytes, status.equals("READY") ? 1 : 0, status.equals("READY") ? Timestamp.from(now) : null, 120, 13);
        if (bytes > 0) objects.put(key, bytes);
        return db.queryForObject("SELECT id FROM video WHERE broadcast_id=?", Long.class, broadcast);
    }

    private long failed(long bytes) {
        long id = replay(channel, "FAILED", bytes);
        db.update("UPDATE video SET failure_reason='STORE_FAILED',attempts=5 WHERE id=?", id);
        return id;
    }

    private String field(long id, String column) {
        return db.queryForObject("SELECT " + column + " FROM video WHERE id=?", String.class, id);
    }

    private Instant nextAttempt(long id) {
        return db.queryForObject("SELECT next_attempt_at FROM video WHERE id=?", Timestamp.class, id).toInstant();
    }

    private Path folder(long id) {
        return root.resolve("recordings/" + field(id, "broadcast_id"));
    }

    private void clip(long id) throws Exception {
        Path file = Files.createDirectories(folder(id).resolve("live/" + channel)).resolve("1700000000-123456.mp4");
        Process process = new ProcessBuilder("ffmpeg", "-loglevel", "error", "-f", "lavfi", "-i",
                "color=size=64x64:rate=1", "-t", "60", "-c:v", "libx264", "-movflags",
                "frag_keyframe+empty_moov", file.toString()).start();
        assertThat(process.waitFor(30, TimeUnit.SECONDS)).isTrue();
        assertThat(process.exitValue()).isZero();
    }

    private MockHttpServletRequestBuilder as(MockHttpServletRequestBuilder request, long member, Role role) {
        return request.header("Origin", "http://localhost:8000").with(authentication(UsernamePasswordAuthenticationToken.authenticated(
                new LoginMember(member, role), null,
                List.of(new org.springframework.security.core.authority.SimpleGrantedAuthority("ROLE_" + role)))));
    }

    private MockHttpServletRequestBuilder mine(MockHttpServletRequestBuilder request) {
        return as(request, owner, Role.STREAMER);
    }

    private MockHttpServletRequestBuilder patchVideo(long id, String body) {
        return patch(LIST + "/" + id).contentType("application/json").content(body);
    }

    private MockHttpServletRequestBuilder setting(String value) {
        return put(SETTING).contentType("application/json").content("{\"setting\":\"" + value + "\"}");
    }

    private void edit(long id, String body) throws Exception {
        mvc.perform(mine(patchVideo(id, body))).andExpect(status().isNoContent());
    }

    private void invalid(long id, String body, String code) throws Exception {
        mvc.perform(mine(patchVideo(id, body))).andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value(code));
    }

    private void deleteVideo(long id) throws Exception {
        mvc.perform(mine(delete(LIST + "/" + id))).andExpect(status().isNoContent());
    }

    private void race(Runnable first, Runnable second) throws Exception {
        var barrier = new CyclicBarrier(2);
        try (var pool = Executors.newFixedThreadPool(2)) {
            var tasks = List.of(first, second).stream().map(task -> pool.submit(() -> {
                barrier.await(5, TimeUnit.SECONDS);
                task.run();
                return null;
            })).toList();
            for (var task : tasks) task.get(30, TimeUnit.SECONDS);
        }
    }

    private void checkQuota() {
        assertThat(db.queryForObject("SELECT SUM(size_bytes) FROM video WHERE kind='REPLAY'", Long.class))
                .isLessThanOrEqualTo(100000);
        assertThat(objects.values().stream().mapToLong(Long::longValue).sum()).isLessThanOrEqualTo(100000);
    }

    private void contendForQuota(String kind) {
        VideoMapper real = session.getMapper(VideoMapper.class);
        var attempts = new CyclicBarrier(2);
        var bothRead = new CountDownLatch(2);
        doAnswer(call -> {
            attempts.await(5, TimeUnit.SECONDS);
            return real.lockQuota(kind);
        }).when(mapper).lockQuota(kind);
        org.mockito.stubbing.Answer<Object> pauseAfterRead = call -> {
            Object result = kind.equals("REPLAY") ? real.usage(call.getArgument(0)) : real.occupiedSlots();
            bothRead.countDown();
            // 잠금이 없으면 두 트랜잭션 모두 같은 합계를 읽고 나서 쓰기 시작한다.
            bothRead.await(1, TimeUnit.SECONDS);
            return result;
        };
        if (kind.equals("REPLAY")) {
            doAnswer(pauseAfterRead).when(mapper).usage(anyLong());
        } else {
            doAnswer(pauseAfterRead).when(mapper).occupiedSlots();
        }
    }

    private Claim claim(long id) {
        Claim claim = new Claim(id, UniqueSuffix.next(), now.plusSeconds(300));
        assertThat(mapper.acquire(claim, now, StudioVideoService.cutoff(now))).isEqualTo(1);
        return claim;
    }

    @Nested
    class ListVideos {
        @Test
        @DisplayName("should return the broadcast end plus twenty four hours only for a retryable failure when the studio opens")
        void deadline() throws Exception {
            failed(0);
            replay(channel, "READY", 1);
            now = now.plusSeconds(86399);
            mvc.perform(mine(get(LIST))).andExpect(status().isOk())
                    .andExpect(jsonPath("$.items[0].retryUntil").doesNotExist())
                    .andExpect(jsonPath("$.items[1].retryUntil").value("2026-01-02T12:00:00Z"));
        }

        @Test
        @DisplayName("should order by creation time before id and show public and retryable failure labels when newer videos have smaller ids")
        void order() {
            long newest = replay(channel, "READY", 1);
            long older = failed(0);
            db.update("UPDATE video SET created_at=? WHERE id=?", Timestamp.from(now.minusSeconds(1)), older);
            var items = studio.list(owner, 0).items();
            assertThat(items).extracting(StudioVideo::id).containsExactly(newest, older);
            assertThat(items.getFirst().isPublic()).isTrue();
            assertThat(items.getLast().retryable()).isTrue();
        }

        @Test
        @DisplayName("should show only own processing public private and failed rows with metadata and status messages newest first when the studio opens")
        void own() throws Exception {
            long saving = replay(channel, "PROCESSING", 0);
            long published = replay(channel, "READY", 100);
            long hidden = replay(channel, "READY", 100);
            db.update("UPDATE video SET is_public=0,published_at=NULL WHERE id=?", hidden);
            long failure = failed(0);
            replay(channel(register()), "READY", 1);
            replay(channel, "RECORDING", 0);
            mvc.perform(mine(get(LIST))).andExpect(status().isOk())
                    .andExpect(jsonPath("$.items.length()").value(4))
                    .andExpect(jsonPath("$.items[0].id").value(failure))
                    .andExpect(jsonPath("$.items[0].status").value("FAILED"))
                    .andExpect(jsonPath("$.items[0].failureReason").value("STORE_FAILED"))
                    .andExpect(jsonPath("$.items[0].retryable").value(true))
                    .andExpect(jsonPath("$.items[1].id").value(hidden))
                    .andExpect(jsonPath("$.items[1].isPublic").value(false))
                    .andExpect(jsonPath("$.items[2].id").value(published))
                    .andExpect(jsonPath("$.items[2].status").value("READY"))
                    .andExpect(jsonPath("$.items[2].isPublic").value(true))
                    .andExpect(jsonPath("$.items[2].title").value("원본"))
                    .andExpect(jsonPath("$.items[2].views").value(13))
                    .andExpect(jsonPath("$.items[2].durationSeconds").value(120))
                    .andExpect(jsonPath("$.items[2].createdAt").value("2026-01-01T12:00:00Z"))
                    .andExpect(jsonPath("$.items[3].id").value(saving))
                    .andExpect(jsonPath("$.items[3].status").value("PROCESSING"));
        }

        @Test
        @DisplayName("should return twenty then one without overlap and reject negative offset when the owner has twenty one videos")
        void paging() throws Exception {
            var ids = new ArrayList<Long>();
            for (int i = 0; i < 21; i++) ids.addFirst(replay(channel, "READY", 1));
            var first = studio.list(owner, 0);
            assertThat(first.items()).extracting(StudioVideo::id).containsExactlyElementsOf(ids.subList(0, 20));
            assertThat(first.hasMore()).isTrue();
            var last = studio.list(owner, 20);
            assertThat(last.items()).extracting(StudioVideo::id).containsExactly(ids.getLast());
            assertThat(last.hasMore()).isFalse();
            mvc.perform(mine(get(LIST + "?offset=-1"))).andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.code").value("INVALID_INPUT"));
        }

        @Test
        @DisplayName("should return 401 to guests and 403 to ordinary members when studio video or replay setting endpoints are called")
        void auth() throws Exception {
            long id = replay(channel, "READY", 100);
            for (var request : List.of(get(LIST), patchVideo(id, "{}"), delete(LIST + "/" + id),
                    post(LIST + "/" + id + "/retry"), setting("NONE"))) {
                mvc.perform(request.header("Origin", "http://localhost:8000")).andExpect(status().isUnauthorized()).andExpect(jsonPath("$.code").value("UNAUTHENTICATED"));
                mvc.perform(as(request, owner, Role.MEMBER)).andExpect(status().isForbidden())
                        .andExpect(jsonPath("$.code").value("FORBIDDEN"));
            }
            assertThat(field(id, "status")).isEqualTo("READY");
            mvc.perform(mine(get(LIST))).andExpect(status().isOk()).andExpect(jsonPath("$.items[0].id").value(id));
        }
    }

    @Nested
    class UpdateReplaySetting {
        @Test
        @DisplayName("should reject a numeric setting and retain REVIEW when the owner sends zero instead of a setting name")
        void number() throws Exception {
            mvc.perform(mine(setting("REVIEW"))).andExpect(status().isOk());
            mvc.perform(mine(put(SETTING).contentType("application/json").content("{\"setting\":0}")))
                    .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("INVALID_INPUT"));
            assertThat(db.queryForObject("SELECT replay_setting FROM channel WHERE id=?", String.class, channel))
                    .isEqualTo("REVIEW");
        }

        @Test
        @DisplayName("should save REVIEW privately and show it on the channel after publication when a broadcast ends under REVIEW")
        void review() throws Exception {
            mvc.perform(mine(setting("REVIEW"))).andExpect(status().isOk()).andExpect(jsonPath("$.replaySetting").value("REVIEW"));
            mvc.perform(mine(get("/api/studio/channel"))).andExpect(jsonPath("$.replaySetting").value("REVIEW"));
            mvc.perform(get("/api/channels/" + channel)).andExpect(jsonPath("$.replaySetting").doesNotHaveJsonPath());
            broadcasts.onAvailable("live/" + channel);
            long id = db.queryForObject("SELECT id FROM video WHERE channel_id=?", Long.class, channel);
            clip(id);
            broadcasts.onUnavailable("live/" + channel);
            now = db.queryForObject("SELECT ended_at FROM broadcast WHERE id=?", Timestamp.class,
                    Long.parseLong(field(id, "broadcast_id"))).toInstant().plusSeconds(11);
            worker.runOnce();
            assertThat(field(id, "status")).isEqualTo("READY");
            assertThat(field(id, "is_public")).isEqualTo("0");
            String url = "/api/channels/" + channel + "/videos";
            mvc.perform(get(url)).andExpect(jsonPath("$.items").isEmpty());
            edit(id, "{\"isPublic\":true}");
            mvc.perform(get(url)).andExpect(jsonPath("$.items[0].id").value(id));
        }

        @Test
        @DisplayName("should preserve the running broadcast and apply NONE only to the next one when a streamer changes settings during live")
        void next() throws Exception {
            broadcasts.onAvailable("live/" + channel);
            mvc.perform(mine(setting("NONE"))).andExpect(status().isOk()).andExpect(jsonPath("$.replaySetting").value("NONE"));
            assertThat(db.queryForObject("SELECT replay_setting FROM broadcast WHERE channel_id=?", String.class, channel))
                    .isEqualTo("AUTO");
            broadcasts.onUnavailable("live/" + channel);
            broadcasts.onAvailable("live/" + channel);
            assertThat(db.queryForList("SELECT replay_setting FROM broadcast WHERE channel_id=? ORDER BY id", String.class, channel))
                    .containsExactly("AUTO", "NONE");
            assertThat(db.queryForObject("SELECT COUNT(*) FROM video WHERE channel_id=?", Integer.class, channel)).isOne();
        }
    }

    @Nested
    class Edit {
        @Test
        @DisplayName("should show the edited title category and ordered tags without changing channel data when the owner edits a READY video")
        void metadata() throws Exception {
            long id = replay(channel, "READY", 100);
            edit(id, """
                    {"title":"  새 제목  ","categoryId":1,"tags":["소통","게임","노래"]}
                    """);
            mvc.perform(mine(get(LIST))).andExpect(jsonPath("$.items[0].title").value("새 제목"))
                    .andExpect(jsonPath("$.items[0].category.name").value("리그 오브 레전드"))
                    .andExpect(jsonPath("$.items[0].tags").value(org.hamcrest.Matchers.contains("소통", "게임", "노래")));
            mvc.perform(get("/api/videos/" + id)).andExpect(jsonPath("$.video.title").value("새 제목"))
                    .andExpect(jsonPath("$.category.id").value(1))
                    .andExpect(jsonPath("$.video.tags").value(org.hamcrest.Matchers.contains("소통", "게임", "노래")));
            mvc.perform(mine(get("/api/studio/channel"))).andExpect(jsonPath("$.title").value("원본"))
                    .andExpect(jsonPath("$.category").isEmpty()).andExpect(jsonPath("$.tags").isEmpty());
        }

        @Test
        @DisplayName("should retain the first public date and ordering when a private video is published again")
        void published() throws Exception {
            long first = replay(channel, "READY", 1);
            String published = field(first, "published_at");
            now = now.plusSeconds(10);
            long second = replay(channel, "READY", 1);
            edit(first, "{\"isPublic\":false}");
            mvc.perform(get("/api/channels/" + channel + "/videos")).andExpect(jsonPath("$.items.length()").value(1));
            now = now.plusSeconds(10);
            edit(first, "{\"isPublic\":true}");
            assertThat(field(first, "published_at")).isEqualTo(published);
            mvc.perform(get("/api/channels/" + channel + "/videos")).andExpect(jsonPath("$.items[0].id").value(second))
                    .andExpect(jsonPath("$.items[1].id").value(first));
        }

        @Test
        @DisplayName("should accept one and fifty characters when a title is supplied")
        void length() throws Exception {
            long id = replay(channel, "READY", 1);
            for (String title : List.of("가", "가".repeat(50))) {
                edit(id, "{\"title\":\"" + title + "\"}");
                assertThat(field(id, "title")).isEqualTo(title);
            }
        }

        @Test
        @DisplayName("should preserve omitted fields and clear only category and tags when null category and empty tags are sent")
        void partial() throws Exception {
            long id = replay(channel, "READY", 1);
            edit(id, """
                    {"title":"변경","categoryId":2,"tags":["태그"],"isPublic":false}
                    """);
            edit(id, """
                    {"categoryId":null,"tags":[]}
                    """);
            var item = studio.list(owner, 0).items().getFirst();
            assertThat(item.title()).isEqualTo("변경");
            assertThat(item.isPublic()).isFalse();
            assertThat(item.category()).isNull();
            assertThat(item.tags()).isEmpty();
        }

        @Test
        @DisplayName("should return 400 for empty blank and fifty one character titles when the owner edits a video")
        void invalidTitle() throws Exception {
            long id = replay(channel, "READY", 1);
            for (String title : List.of("", "   ", "가".repeat(51))) {
                invalid(id, "{\"title\":\"" + title + "\"}", "INVALID_INPUT");
                assertThat(field(id, "title")).isEqualTo("원본");
            }
        }

        @Test
        @DisplayName("should preserve another channel and return 404 on edit and retry and 204 on delete when a different streamer submits the id")
        void other() throws Exception {
            long id = failed(1);
            long other = register();
            channel(other);
            mvc.perform(as(patchVideo(id, "{\"title\":\"변경\"}"), other, Role.STREAMER))
                    .andExpect(status().isNotFound()).andExpect(jsonPath("$.code").value("VIDEO_NOT_FOUND"));
            mvc.perform(as(post(LIST + "/" + id + "/retry"), other, Role.STREAMER))
                    .andExpect(status().isNotFound()).andExpect(jsonPath("$.code").value("VIDEO_NOT_FOUND"));
            mvc.perform(as(delete(LIST + "/" + id), other, Role.STREAMER)).andExpect(status().isNoContent());
            assertThat(field(id, "status")).isEqualTo("FAILED");
            assertThat(field(id, "title")).isEqualTo("원본");
            assertThat(field(id, "attempts")).isEqualTo("5");
            assertThat(objects).containsKey(field(id, "object_name"));
        }

        @Test
        @DisplayName("should reject unknown category duplicate tags six tags and sixteen character tags but accept five distinct fifteen character tags when metadata changes")
        void tags() throws Exception {
            long id = replay(channel, "READY", 1);
            invalid(id, "{\"categoryId\":999999}", "CATEGORY_NOT_FOUND");
            invalid(id, """
                    {"tags":["Hi","hi"]}
                    """, "TAG_DUPLICATED");
            invalid(id, """
                    {"tags":["a","b","c","d","e","f"]}
                    """, "INVALID_INPUT");
            invalid(id, "{\"tags\":[\"" + "가".repeat(16) + "\"]}", "INVALID_INPUT");
            assertThat(studio.list(owner, 0).items().getFirst().tags()).isEmpty();
            var tags = List.of("a","b","c","d","e").stream().map(s -> s.repeat(15)).toList();
            edit(id, "{\"tags\":[\"" + String.join("\",\"", tags) + "\"]}");
            assertThat(studio.list(owner, 0).items().getFirst().tags()).containsExactlyElementsOf(tags);
        }
    }

    @Nested
    class Delete {
        @Test
        @DisplayName("should hide the video from every list immediately then remove object image tags and row when the owner confirms deletion")
        void remove() throws Exception {
            long id = replay(channel, "READY", 100);
            String key = field(id, "object_name");
            Path image = Files.createFile(root.resolve("images/" + IMAGE));
            Path folder = Files.createDirectories(folder(id));
            db.update("UPDATE video SET image_name=? WHERE id=?", IMAGE, id);
            db.update("INSERT INTO video_tag(video_id,sort_order,name) VALUES(?,1,'태그')", id);
            deleteVideo(id);
            assertThat(studio.list(owner, 0).items()).isEmpty();
            mvc.perform(get("/api/channels/" + channel + "/videos")).andExpect(jsonPath("$.items").isEmpty());
            mvc.perform(mine(get("/api/videos/" + id))).andExpect(status().isNotFound());
            assertThat(field(id, "status")).isEqualTo("DELETING");
            worker.runOnce();
            assertThat(objects).doesNotContainKey(key);
            assertThat(image).doesNotExist();
            assertThat(folder).doesNotExist();
            assertThat(db.queryForObject("SELECT COUNT(*) FROM video_tag WHERE video_id=?", Integer.class, id)).isZero();
            assertThat(db.queryForObject("SELECT COUNT(*) FROM video WHERE id=?", Integer.class, id)).isZero();
        }

        @Test
        @DisplayName("should resume cleanup and return 204 again when storage recovers after repeated deletion")
        void outage() throws Exception {
            long id = replay(channel, "READY", 100);
            String key = field(id, "object_name");
            deleteVideo(id);
            doThrow(new IllegalStateException("offline")).doAnswer(call -> objects.remove(key)).when(store).delete(key);
            worker.runOnce();
            assertThat(field(id, "size_bytes")).isEqualTo("100");
            assertThat(objects).containsKey(key);
            deleteVideo(id);
            now = now.plusSeconds(59);
            worker.runOnce();
            assertThat(objects).containsKey(key);
            now = now.plusSeconds(1);
            worker.runOnce();
            assertThat(objects).doesNotContainKey(key);
            assertThat(db.queryForObject("SELECT COUNT(*) FROM video WHERE id=?", Integer.class, id)).isZero();
            deleteVideo(id);
        }

        @Test
        @DisplayName("should return 409 VIDEO_BUSY when state is RECORDING or PROCESSING or the failed broadcast is still live")
        void busy() throws Exception {
            long saving = replay(channel, "PROCESSING", 0);
            long live = replay(channel, "RECORDING", 0);
            for (long id : List.of(saving, live)) {
                mvc.perform(mine(delete(LIST + "/" + id))).andExpect(status().isConflict())
                        .andExpect(jsonPath("$.code").value("VIDEO_BUSY"));
                mvc.perform(mine(patchVideo(id, "{\"title\":\"변경\"}"))).andExpect(status().isConflict())
                        .andExpect(jsonPath("$.code").value("VIDEO_BUSY"));
            }
            db.update("UPDATE video SET status='FAILED',failure_reason='RECORDING_LIMIT' WHERE id=?", live);
            mvc.perform(mine(delete(LIST + "/" + live))).andExpect(status().isConflict())
                    .andExpect(jsonPath("$.code").value("VIDEO_BUSY"));
            assertThat(field(live, "status")).isEqualTo("FAILED");
            assertThat(field(saving, "status")).isEqualTo("PROCESSING");
        }
    }

    @Nested
    class Retry {
        @Test
        @DisplayName("should restart once with attempts reset when two requests meet at 23 hours 59 minutes 59 seconds after broadcast end")
        void restart() throws Exception {
            long id = failed(0);
            clip(id);
            now = now.plusSeconds(86399);
            assertThat(studio.list(owner, 0).items().getFirst().retryable()).isTrue();
            var successes = new java.util.concurrent.atomic.AtomicInteger();
            Runnable request = () -> {
                try {
                    studio.retry(owner, id);
                    successes.incrementAndGet();
                } catch (com.livestream.common.error.BusinessException failure) {
                    assertThat(failure.getCode()).isEqualTo(com.livestream.common.error.ErrorCode.VIDEO_NOT_RETRYABLE);
                }
            };
            race(request, request);
            assertThat(successes.get()).isOne();
            assertThat(field(id, "status")).isEqualTo("PROCESSING");
            assertThat(field(id, "attempts")).isEqualTo("0");
            worker.runOnce();
            assertThat(field(id, "status")).isEqualTo("READY");
            assertThat(objects).hasSize(1);
            assertThat(studio.list(owner, 0).items()).hasSize(1);
        }

        @Test
        @DisplayName("should reject a nonfailed row with a retained STORE_FAILED reason when the status predicate alone distinguishes it from a failed row")
        void nonfailed() throws Exception {
            long id = failed(0);
            db.update("UPDATE video SET status='DELETING' WHERE id=?", id);
            mvc.perform(mine(post(LIST + "/" + id + "/retry"))).andExpect(status().isConflict())
                    .andExpect(jsonPath("$.code").value("VIDEO_NOT_RETRYABLE"));
            assertThat(field(id, "status")).isEqualTo("DELETING");
            assertThat(field(id, "attempts")).isEqualTo("5");
        }

        @Test
        @DisplayName("should hide retry return 409 VIDEO_NOT_RETRYABLE and clean the folder on sweep when exactly 24 hours have elapsed since broadcast end")
        void expired() throws Exception {
            long id = failed(0);
            Path folder = Files.createDirectories(folder(id));
            now = now.plusSeconds(86400);
            assertThat(studio.list(owner, 0).items().getFirst().retryable()).isFalse();
            mvc.perform(mine(post(LIST + "/" + id + "/retry"))).andExpect(status().isConflict())
                    .andExpect(jsonPath("$.code").value("VIDEO_NOT_RETRYABLE"));
            cleanup.sweep(now);
            assertThat(folder).doesNotExist();
            assertThat(field(id, "status")).isEqualTo("FAILED");
        }
    }

    @Nested
    class RunOnce {
        @Test
        @DisplayName("should save both replays without consuming the fifth attempt on lock contention when a latch holds the first PUT and the second worker claims a video thirty two ids apart before release")
        void collidingSlot() throws Exception {
            long first = replay(channel, "PROCESSING", 0);
            for (int i = 0; i < 31; i++) replay(channel, "READY", 0);
            long second = replay(channel, "PROCESSING", 0);
            assertThat(second - first).isEqualTo(32);
            db.update("UPDATE video SET attempts=4 WHERE id=?", second);
            clip(first);
            clip(second);
            var writing = new CountDownLatch(1);
            var release = new CountDownLatch(1);
            doAnswer(call -> {
                writing.countDown();
                assertThat(release.await(10, TimeUnit.SECONDS)).isTrue();
                objects.put(call.getArgument(0), Files.size(call.getArgument(1)));
                return null;
            }).when(store).put(any(), any());
            try (var pool = Executors.newSingleThreadExecutor()) {
                var original = pool.submit(worker::runOnce);
                try {
                    assertThat(writing.await(5, TimeUnit.SECONDS)).isTrue();
                    worker.runOnce();
                    assertThat(field(second, "status")).isEqualTo("PROCESSING");
                    assertThat(field(second, "attempts")).isEqualTo("4");
                } finally {
                    release.countDown();
                }
                original.get(10, TimeUnit.SECONDS);
            }
            now = now.plusSeconds(10);
            worker.runOnce();
            assertThat(field(first, "status")).isEqualTo("READY");
            assertThat(field(second, "status")).isEqualTo("READY");
            assertThat(objects).containsOnlyKeys(field(first, "object_name"), field(second, "object_name"));
            checkQuota();
        }

        @Test
        @DisplayName("should mark the replay failed and retain its reservation before lease expiry when a latch pauses the size check until the clock reaches twenty four hours after a claim ten seconds earlier")
        void expiredDuringPut() throws Exception {
            long id = replay(channel, "PROCESSING", 0);
            clip(id);
            now = now.plusSeconds(86390);
            var checking = new CountDownLatch(1);
            var release = new CountDownLatch(1);
            String key = field(id, "object_name");
            when(store.size(key)).thenAnswer(call -> {
                checking.countDown();
                assertThat(release.await(10, TimeUnit.SECONDS)).isTrue();
                return objects.get(key);
            });
            try (var pool = Executors.newSingleThreadExecutor()) {
                var original = pool.submit(worker::runOnce);
                try {
                    assertThat(checking.await(5, TimeUnit.SECONDS)).isTrue();
                    now = now.plusSeconds(10);
                } finally {
                    release.countDown();
                }
                original.get(10, TimeUnit.SECONDS);
            }
            assertThat(field(id, "status")).isEqualTo("FAILED");
            assertThat(field(id, "claim_token")).isNull();
            assertThat(field(id, "failure_reason")).isEqualTo("STORE_FAILED");
            assertThat(objects).containsKey(key);
            assertThat(field(id, "size_bytes")).isEqualTo(objects.get(key).toString());
            deleteVideo(id);
        }

        @Test
        @DisplayName("should keep stored bytes within quota when a latch blocks the fifth PUT before writing and the lease expires before deletion and a replacement save finish")
        void latePut() throws Exception {
            long id = replay(channel, "PROCESSING", 0);
            db.update("UPDATE video SET attempts=4 WHERE id=?", id);
            clip(id);
            long replacement = replay(channel, "PROCESSING", 0);
            db.update("UPDATE video SET next_attempt_at=? WHERE id=?", Timestamp.from(now.plusSeconds(301)), replacement);
            var writing = new CountDownLatch(1);
            var release = new CountDownLatch(1);
            doAnswer(call -> {
                long bytes = Files.size(call.getArgument(1));
                writing.countDown();
                assertThat(release.await(10, TimeUnit.SECONDS)).isTrue();
                objects.put(call.getArgument(0), bytes);
                return null;
            }).when(store).put(any(), any());
            try (var pool = Executors.newSingleThreadExecutor()) {
                var original = pool.submit(worker::runOnce);
                try {
                    assertThat(writing.await(5, TimeUnit.SECONDS)).isTrue();
                    now = now.plusSeconds(300);
                    worker.runOnce();
                    assertThat(field(id, "status")).isEqualTo("FAILED");
                    deleteVideo(id);
                    worker.runOnce();
                    now = now.plusSeconds(1);
                    if (quota.reserveReplay(claim(replacement), 100000)) {
                        objects.put(field(replacement, "object_name"), 100000L);
                    }
                } finally {
                    release.countDown();
                }
                original.get(10, TimeUnit.SECONDS);
            }
            checkQuota();
            assertThat(field(id, "status")).isEqualTo("DELETING");
            assertThat(field(replacement, "size_bytes")).isEqualTo("0");
            now = now.plusSeconds(60);
            worker.runOnce();
            assertThat(objects).isEmpty();
            assertThat(quota.reserveReplay(claim(replacement), 100000)).isTrue();
        }
    }

    @Nested
    class ReserveReplay {
        @Test
        @DisplayName("should keep the oldest replay ready when a latch pauses a claimed job before reservation and the clock crosses twenty four hours with the quota full before release")
        void expiresBeforeReservation() throws Exception {
            long oldest = replay(channel, "READY", 100000);
            long id = replay(channel, "PROCESSING", 0);
            now = now.plusSeconds(86390);
            var claim = claim(id);
            var paused = new CountDownLatch(1);
            var release = new CountDownLatch(1);
            try (var pool = Executors.newSingleThreadExecutor()) {
                var result = pool.submit(() -> {
                    paused.countDown();
                    assertThat(release.await(10, TimeUnit.SECONDS)).isTrue();
                    return quota.reserveReplay(claim, 1);
                });
                try {
                    assertThat(paused.await(5, TimeUnit.SECONDS)).isTrue();
                    now = now.plusSeconds(10);
                } finally {
                    release.countDown();
                }
                assertThat(result.get(10, TimeUnit.SECONDS)).isFalse();
            }
            assertThat(field(oldest, "status")).isEqualTo("READY");
            assertThat(field(id, "status")).isEqualTo("FAILED");
            assertThat(objects).containsOnlyKeys(field(oldest, "object_name"));
        }

        @Test
        @DisplayName("should preserve the second oldest replay when a latch pauses after the usage query and the owner commits deletion of the oldest replay before victim selection")
        void manualDelete() throws Exception {
            long oldest = replay(channel, "READY", 20);
            long keep = replay(channel, "READY", 99980);
            var incoming = claim(replay(channel, "PROCESSING", 0));
            var read = new CountDownLatch(1);
            var deleting = new CountDownLatch(1);
            var committed = new CountDownLatch(1);
            var real = session.getMapper(VideoMapper.class);
            doAnswer(call -> {
                var usage = real.usage(incoming.videoId());
                read.countDown();
                assertThat(deleting.await(5, TimeUnit.SECONDS)).isTrue();
                committed.await(1, TimeUnit.SECONDS);
                return usage;
            }).when(mapper).usage(incoming.videoId());
            try (var pool = Executors.newFixedThreadPool(2)) {
                var reserve = pool.submit(() -> quota.reserveReplay(incoming, 20));
                assertThat(read.await(5, TimeUnit.SECONDS)).isTrue();
                var delete = pool.submit(() -> {
                    deleting.countDown();
                    studio.delete(owner, oldest);
                    committed.countDown();
                });
                assertThat(reserve.get(10, TimeUnit.SECONDS)).isFalse();
                delete.get(10, TimeUnit.SECONDS);
            }
            assertThat(field(oldest, "status")).isEqualTo("DELETING");
            assertThat(field(keep, "status")).isEqualTo("READY");
            assertThat(field(incoming.videoId(), "size_bytes")).isEqualTo("0");
        }

        @Test
        @DisplayName("should serialize two reservations that fit separately but exceed the limit together and check both sums after each commit when the oldest row has a larger id")
        void serialize() throws Exception {
            long keep = replay(channel, "READY", 99900);
            long oldest = replay(channel, "READY", 40);
            db.update("UPDATE video SET created_at=? WHERE id=?", Timestamp.from(now.minusSeconds(1)), oldest);
            var first = claim(replay(channel, "PROCESSING", 0));
            var second = claim(replay(channel(register()), "PROCESSING", 0));
            contendForQuota("REPLAY");
            Runnable reserveFirst = () -> {
                quota.reserveReplay(first, 50);
                checkQuota();
            };
            Runnable reserveSecond = () -> {
                quota.reserveReplay(second, 50);
                checkQuota();
            };
            race(reserveFirst, reserveSecond);
            assertThat(field(oldest, "status")).isEqualTo("DELETING");
            assertThat(field(keep, "status")).isEqualTo("READY");
            assertThat(List.of(field(first.videoId(), "size_bytes"), field(second.videoId(), "size_bytes")))
                    .containsExactlyInAnyOrder("50", "0");
        }

        @Test
        @DisplayName("should keep both row and object sums within quota throughout and finish both saves when two workers compete near capacity through more than five waits")
        void concurrent() throws Exception {
            long oldest = replay(channel, "READY", 80000);
            long keep = replay(channel, "READY", 20000);
            long first = replay(channel, "PROCESSING", 0);
            long second = replay(channel(register()), "PROCESSING", 0);
            clip(first);
            clip(second);
            race(worker::runOnce, worker::runOnce);
            assertThat(field(oldest, "status")).isEqualTo("DELETING");
            db.update("UPDATE video SET next_attempt_at=? WHERE id=?", Timestamp.from(now.plusSeconds(100)), oldest);
            for (int i = 0; i < 6; i++) {
                now = now.plusSeconds(10);
                race(worker::runOnce, worker::runOnce);
                checkQuota();
                assertThat(field(first, "attempts")).isEqualTo("0");
                assertThat(field(second, "attempts")).isEqualTo("0");
                assertThat(field(keep, "status")).isEqualTo("READY");
                assertThat(objects).hasSize(2);
            }
            now = now.plusSeconds(40);
            worker.runOnce();
            race(worker::runOnce, worker::runOnce);
            worker.runOnce();
            checkQuota();
            assertThat(field(first, "status")).isEqualTo("READY");
            assertThat(field(second, "status")).isEqualTo("READY");
            assertThat(objects).containsOnlyKeys(field(first, "object_name"), field(second, "object_name"), field(keep, "object_name"));
        }

        @Test
        @DisplayName("should evict none at exact fit and only the oldest required READY replays at one byte over when private and public replays span channels")
        void fit() throws Exception {
            long oldest = replay(channel, "READY", 20);
            db.update("INSERT INTO chat_message VALUES(?,1,1,?,'시청자','글',0)", oldest, owner);
            db.update("UPDATE video SET is_public=0 WHERE id=?", oldest);
            long other = replay(channel(register()), "READY", 30);
            long keep = replay(channel, "READY", 99900);
            long pending = replay(channel, "PROCESSING", 0);
            assertThat(quota.reserveReplay(claim(pending), 50)).isTrue();
            assertThat(field(oldest, "status")).isEqualTo("READY");
            assertThat(field(other, "status")).isEqualTo("READY");
            assertThat(field(pending, "size_bytes")).isEqualTo("50");
            long next = replay(channel, "PROCESSING", 0);
            assertThat(quota.reserveReplay(claim(next), 1)).isFalse();
            assertThat(field(oldest, "status")).isEqualTo("DELETING");
            assertThat(field(other, "status")).isEqualTo("READY");
            assertThat(field(keep, "status")).isEqualTo("READY");
            assertThat(field(next, "size_bytes")).isEqualTo("0");
            worker.runOnce();
            assertThat(db.queryForObject("SELECT COUNT(*) FROM chat_message WHERE video_id=?", Integer.class, oldest)).isZero();
        }

        @Test
        @DisplayName("should count pending deletion until removal without scheduling extra victims when two rounds see the same shortfall")
        void pending() throws Exception {
            long oldest = replay(channel, "READY", 50);
            long keep = replay(channel, "READY", 99950);
            long next = replay(channel, "PROCESSING", 0);
            for (int i = 0; i < 2; i++) {
                assertThat(quota.reserveReplay(claim(next), 50)).isFalse();
                assertThat(field(oldest, "status")).isEqualTo("DELETING");
                assertThat(field(keep, "status")).isEqualTo("READY");
                assertThat(field(next, "size_bytes")).isEqualTo("0");
                assertThat(field(next, "attempts")).isEqualTo("0");
                assertThat(field(next, "claim_token")).isNull();
                now = now.plusSeconds(10);
            }
            worker.runOnce();
            assertThat(quota.reserveReplay(claim(next), 50)).isTrue();
            assertThat(field(next, "size_bytes")).isEqualTo("50");
        }

        @Test
        @DisplayName("should keep every READY replay and look again after sixty seconds without using an attempt when a failed or waiting save holds the space that eviction cannot free")
        void insufficient() throws Exception {
            for (String holder : List.of("FAILED", "PROCESSING")) {
                long holding = holder.equals("FAILED") ? failed(60000) : replay(channel, holder, 60000);
                long keep = replay(channel, "READY", 30000);
                long next = replay(channel, "PROCESSING", 0);
                assertThat(quota.reserveReplay(claim(next), 50000)).isFalse();
                assertThat(field(keep, "status")).as(holder).isEqualTo("READY");
                assertThat(field(next, "size_bytes")).isEqualTo("0");
                assertThat(field(next, "attempts")).isEqualTo("0");
                assertThat(field(next, "claim_token")).isNull();
                assertThat(nextAttempt(next)).isEqualTo(now.plusSeconds(60));
                for (long id : List.of(holding, keep, next)) db.update("DELETE FROM video WHERE id=?", id);
            }
        }

        @Test
        @DisplayName("should reserve without evicting when the space is released during the sixty second wait")
        void released() throws Exception {
            long holding = failed(60000);
            long keep = replay(channel, "READY", 30000);
            long next = replay(channel, "PROCESSING", 0);
            assertThat(quota.reserveReplay(claim(next), 50000)).isFalse();
            deleteVideo(holding);
            worker.runOnce();
            now = now.plusSeconds(60);
            assertThat(quota.reserveReplay(claim(next), 50000)).isTrue();
            assertThat(field(keep, "status")).isEqualTo("READY");
            assertThat(field(next, "size_bytes")).isEqualTo("50000");
        }

        @Test
        @DisplayName("should evict none when all READY replays are one byte short and evict all when they free exactly the needed space")
        void exactlyEnough() throws Exception {
            failed(30000);
            long oldest = replay(channel, "READY", 20000);
            long newest = replay(channel, "READY", 30000);
            long next = replay(channel, "PROCESSING", 0);
            assertThat(quota.reserveReplay(claim(next), 70001)).isFalse();
            assertThat(field(oldest, "status")).isEqualTo("READY");
            assertThat(field(newest, "status")).isEqualTo("READY");
            now = now.plusSeconds(60);
            assertThat(quota.reserveReplay(claim(next), 70000)).isFalse();
            assertThat(field(oldest, "status")).isEqualTo("DELETING");
            assertThat(field(newest, "status")).isEqualTo("DELETING");
            assertThat(nextAttempt(next)).isEqualTo(now.plusSeconds(10));
        }

        @Test
        @DisplayName("should evict the READY replay and look again after ten seconds when it frees the space still missing after pending deletions")
        void enoughWithPendingDeletion() {
            failed(30000);
            replay(channel, "DELETING", 20000);
            long oldest = replay(channel, "READY", 20000);
            long next = replay(channel, "PROCESSING", 0);
            assertThat(quota.reserveReplay(claim(next), 60000)).isFalse();
            assertThat(field(oldest, "status")).isEqualTo("DELETING");
            assertThat(nextAttempt(next)).isEqualTo(now.plusSeconds(10));
        }

        @Test
        @DisplayName("should retain the reservation until object removal succeeds when retry expires during a storage outage")
        void expiredReservation() throws Exception {
            long id = failed(100000);
            String key = field(id, "object_name");
            now = now.plusSeconds(86400);
            doThrow(new IllegalStateException("offline")).doAnswer(call -> objects.remove(key)).when(store).delete(key);
            cleanup.sweep(now);
            assertThat(field(id, "size_bytes")).isEqualTo("100000");
            assertThat(objects).containsKey(key);
            long pending = replay(channel, "PROCESSING", 0);
            assertThat(quota.reserveReplay(claim(pending), 1)).isFalse();
            cleanup.sweep(now.plusSeconds(3600));
            assertThat(objects).doesNotContainKey(key);
            assertThat(field(id, "size_bytes")).isEqualTo("0");
            now = now.plusSeconds(3600);
            assertThat(quota.reserveReplay(claim(pending), 1)).isTrue();
        }

        @Test
        @DisplayName("should leave every older replay intact when remux fails or the result is unreadable")
        void broken() throws Exception {
            long oldest = replay(channel, "READY", 100000);
            long pending = replay(channel, "PROCESSING", 0);
            clip(pending);
            var real = new ProcessBuilder().redirectError(ProcessBuilder.Redirect.DISCARD);
            try (var processes = mockConstruction(ProcessBuilder.class, (builder, context) -> {
                var args = (String[]) context.arguments().getFirst();
                when(builder.redirectError(ProcessBuilder.Redirect.DISCARD)).thenReturn(builder);
                when(builder.start()).thenAnswer(call -> {
                    if (args[0].equals("ffmpeg")) throw new java.io.IOException("remux failed");
                    return real.command(args).start();
                });
            })) {
                worker.runOnce();
                assertThat(processes.constructed()).hasSize(2);
            }
            assertThat(field(pending, "attempts")).isEqualTo("1");
            assertThat(field(oldest, "status")).isEqualTo("READY");
            Path output = Files.createDirectories(folder(pending).resolve("out")).resolve("final.mp4");
            Files.writeString(output, "broken");
            now = now.plusSeconds(60);
            worker.runOnce();
            assertThat(field(pending, "status")).isEqualTo("PROCESSING");
            assertThat(field(oldest, "status")).isEqualTo("READY");
            assertThat(objects).containsOnlyKeys(field(oldest, "object_name"));
            Files.delete(output);
            now = now.plusSeconds(120);
            worker.runOnce();
            assertThat(field(oldest, "status")).isEqualTo("DELETING");
            assertThat(field(pending, "status")).isEqualTo("PROCESSING");
        }
    }

    @Nested
    class ReserveRecording {
        @Test
        @DisplayName("should block the second quota read until the first commits when five slots are occupied and show the limit message for each rejected broadcast at six slots")
        void serialize() throws Exception {
            for (int i = 0; i < 5; i++) replay(channel, "PROCESSING", 0);
            long first = channel(register());
            long second = channel(register());
            contendForQuota("RECORDING");
            race(() -> broadcasts.onAvailable("live/" + first), () -> broadcasts.onAvailable("live/" + second));
            assertThat(mapper.occupiedSlots()).isEqualTo(6);
            assertThat(db.queryForList("SELECT status FROM video WHERE channel_id IN (?,?)", String.class, first, second))
                    .containsExactlyInAnyOrder("RECORDING", "FAILED");
            verify(media, times(1)).startRecording(anyLong(), anyLong());
        }

        @Test
        @DisplayName("should start one recording only when two broadcasts compete with five occupied slots including pending saves and retryable failures")
        void last() throws Exception {
            for (int i = 0; i < 3; i++) replay(channel, "PROCESSING", 0);
            failed(0);
            replay(channel, "RECORDING", 0);
            long first = channel(register());
            long second = channel(register());
            race(() -> broadcasts.onAvailable("live/" + first), () -> broadcasts.onAvailable("live/" + second));
            assertThat(db.queryForList("SELECT status FROM video WHERE channel_id IN (?,?)", String.class, first, second))
                    .containsExactlyInAnyOrder("RECORDING", "FAILED");
            assertThat(db.queryForObject("SELECT failure_reason FROM video WHERE channel_id IN (?,?) AND status='FAILED'",
                    String.class, first, second)).isEqualTo("RECORDING_LIMIT");
            verify(media, times(1)).startRecording(anyLong(), anyLong());
        }

        @Test
        @DisplayName("should preserve both live streams and show 동시에 녹화할 수 있는 방송 수를 넘어 저장하지 못했습니다 twice when both arrive with six slots taken")
        void full() throws Exception {
            for (int i = 0; i < 6; i++) replay(channel, "PROCESSING", 0);
            long other = register();
            long first = channel(other);
            long third = register();
            long second = channel(third);
            race(() -> broadcasts.onAvailable("live/" + first), () -> broadcasts.onAvailable("live/" + second));
            verify(media, never()).startRecording(anyLong(), anyLong());
            for (long id : List.of(first, second)) {
                mvc.perform(get("/api/channels/" + id)).andExpect(jsonPath("$.live").value(true));
            }
            for (long member : List.of(other, third)) {
                var video = studio.list(member, 0).items().getFirst();
                assertThat(video.status()).isEqualTo("FAILED");
                assertThat(video.failureReason()).isEqualTo("RECORDING_LIMIT");
                assertThat(video.retryable()).isFalse();
            }
        }

        @Test
        @DisplayName("should keep the skipped broadcast unrecorded when another slot opens later")
        void skipped() throws Exception {
            for (int i = 0; i < 6; i++) replay(channel, "PROCESSING", 0);
            long other = register();
            long next = channel(other);
            broadcasts.onAvailable("live/" + next);
            assertThat(studio.list(other, 0).items().getFirst().failureReason()).isEqualTo("RECORDING_LIMIT");
            db.update("DELETE FROM video WHERE channel_id=?", channel);
            // 같은 테스트 DB에서 다른 클래스가 시작한 방송도 대조 대상이다.
            recordings.reconcile();
            verify(media, never()).startRecording(eq(next), anyLong());
            assertThat(db.queryForObject("SELECT COUNT(*) FROM video WHERE channel_id=?", Integer.class, next)).isOne();
            assertThat(db.queryForObject("SELECT status FROM video WHERE channel_id=?", String.class, next))
                    .isEqualTo("FAILED");
            assertThat(studio.list(other, 0).items().getFirst().failureReason()).isEqualTo("RECORDING_LIMIT");
        }
    }

    @Nested
    class Sweep {
        @Test
        @DisplayName("should stop processing and preserve the reservation when object listing fails at the twenty four hour cutoff before the worker runs again")
        void listingFailure() throws Exception {
            long id = replay(channel, "PROCESSING", 100000);
            clip(id);
            now = now.plusSeconds(86400);
            when(store.list()).thenThrow(new IllegalStateException("offline"));
            cleanup.sweep(now);
            worker.runOnce();
            assertThat(field(id, "status")).isEqualTo("FAILED");
            assertThat(field(id, "size_bytes")).isEqualTo("100000");
            assertThat(objects).containsOnlyKeys(field(id, "object_name"));
            assertThat(folder(id)).exists();
            verify(store, never()).put(any(), any());
            verify(store, never()).delete(any());
        }

        @Test
        @DisplayName("should delete only orphan folders and unused objects and images aged two hours while keeping those aged 7199 seconds when cleanup runs")
        void orphan() throws Exception {
            long pending = replay(channel, "PROCESSING", 100);
            Path keep = Files.createDirectories(folder(pending));
            Path orphan = Files.createDirectories(root.resolve("recordings/9999999"));
            String key = field(pending, "object_name");
            String older = "videos/abcdefghijklmnopqrstuv.mp4";
            String newer = "videos/abcdefghijklmnopqrstu1.mp4";
            objects.put(older, 1L);
            objects.put(newer, 1L);
            when(store.list()).thenReturn(Map.of(key, now.minusSeconds(7200), older, now.minusSeconds(7200),
                    newer, now.minusSeconds(7199)));
            Path used = Files.createFile(root.resolve("images/" + IMAGE));
            db.update("UPDATE video SET image_name=? WHERE id=?", IMAGE, pending);
            Path old = Files.createFile(root.resolve("images/abcdefghijklmnopqrstu2.jpg"));
            Path recent = Files.createFile(root.resolve("images/abcdefghijklmnopqrstu3.jpg"));
            for (var file : List.of(used, old)) Files.setLastModifiedTime(file, FileTime.from(now.minusSeconds(7200)));
            Files.setLastModifiedTime(recent, FileTime.from(now.minusSeconds(7199)));
            cleanup.sweep(now);
            assertThat(orphan).doesNotExist();
            assertThat(keep).exists();
            assertThat(objects).containsOnlyKeys(key, newer);
            assertThat(old).doesNotExist();
            assertThat(recent).exists();
            assertThat(used).exists();
        }

        @Test
        @DisplayName("should preserve every file when database lookup fails after file listing")
        void dbFailure() throws Exception {
            Path orphan = Files.createDirectories(root.resolve("recordings/9999999"));
            Path image = Files.createFile(root.resolve("images/" + IMAGE));
            Files.setLastModifiedTime(image, FileTime.from(now.minusSeconds(7200)));
            String key = "videos/abcdefghijklmnopqrstuv.mp4";
            objects.put(key, 1L);
            when(store.list()).thenReturn(Map.of(key, now.minusSeconds(7200)));
            doThrow(new org.springframework.dao.DataAccessResourceFailureException("offline")).when(mapper).retainedFiles();
            cleanup.sweep(now);
            var order = inOrder(store, mapper);
            order.verify(store).list();
            order.verify(mapper).retainedFiles();
            assertThat(image).exists();
            assertThat(orphan).exists();
            assertThat(objects).containsKey(key);
        }
    }
}
