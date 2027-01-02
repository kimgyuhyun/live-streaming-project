package com.livestream.video;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.livestream.TestcontainersConfiguration;
import com.livestream.UniqueSuffix;
import com.livestream.broadcast.MediaMtxClient;
import com.livestream.channel.StudioTermsService;
import com.livestream.member.LoginMember;
import com.livestream.member.MemberService;
import com.livestream.member.Role;
import com.livestream.member.SignUpRequest;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.data.redis.RedisConnectionFailureException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

@SpringBootTest
@AutoConfigureMockMvc
@Import(TestcontainersConfiguration.class)
@Testcontainers
class VideoUploadServiceTest {
    @TempDir static Path root;
    @Container static final GenericContainer<?> storage = new GenericContainer<>("chrislusf/seaweedfs:4.59")
            .withEnv("AWS_ACCESS_KEY_ID", "check193")
            .withEnv("AWS_SECRET_ACCESS_KEY", "check193-pass")
            .withCommand("mini", "-dir=/data", "-bucket=videos", "-master.telemetry=false",
                    "-s3.allowedOrigins=http://localhost:8000")
            .withExposedPorts(8333)
            .waitingFor(Wait.forHttp("/").forStatusCode(403));

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry properties) {
        properties.add("app.video.endpoint", () -> "http://" + storage.getHost() + ":" + storage.getMappedPort(8333));
        properties.add("app.video.browser-endpoint", () -> "http://127.0.0.1:" + storage.getMappedPort(8333));
        properties.add("app.video.bucket", () -> "videos");
        properties.add("app.video.local-cors-origin", () -> ORIGIN);
        properties.add("app.video.access-key", () -> "check193");
        properties.add("app.video.secret-key", () -> "check193-pass");
        properties.add("app.video.recordings", () -> root.resolve("recordings"));
        properties.add("app.video.images", () -> root.resolve("images"));
    }

    @Autowired JdbcTemplate db;
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired MemberService members;
    @Autowired VideoUploadService uploads;
    @Autowired VideoWorker worker;
    @Autowired ReplayProcessor replays;
    @Autowired UploadProcessor processor;
    @Autowired VideoCleanup cleanup;
    @Autowired VideoQueryService videos;
    @Autowired StudioVideoService studio;
    @Autowired VideoMapper mapper;
    @MockitoSpyBean VideoStore store;
    @MockitoSpyBean StringRedisTemplate redis;
    @MockitoBean MediaMtxClient media;
    @MockitoBean StudioTermsService terms;
    @MockitoBean Clock clock;
    private static final String ORIGIN = "http://localhost:8000";
    private static final String LIST = "/api/studio/videos";
    private static final String START = LIST + "/uploads";
    private final Instant base = Instant.now().truncatedTo(ChronoUnit.MILLIS);
    private Instant now = base;
    private long owner;
    private long channel;
    private long other;
    private long otherChannel;

    @BeforeEach
    void setup() {
        when(clock.instant()).thenAnswer(call -> now);
        when(terms.hasAgreed(anyLong())).thenReturn(true);
        owner = register();
        other = register();
        channel = channel(owner);
        otherChannel = channel(other);
    }

    @AfterEach
    void clear() {
        for (long id : List.of(channel, otherChannel)) {
            db.update("DELETE FROM video_tag WHERE video_id IN (SELECT id FROM video WHERE channel_id=?)", id);
            db.update("DELETE FROM video WHERE channel_id=?", id);
            redis.delete("video:upload:rate:" + id);
        }
        store.list().keySet().forEach(store::delete);
    }

    private long register() {
        String suffix = UniqueSuffix.next();
        return members.signUp(new SignUpRequest("v" + suffix + "@example.com", "abcd1234", "영상" + suffix)).id();
    }

    private long channel(long member) {
        db.update("INSERT INTO channel(member_id,name,title) VALUES(?,?,'원본')", member, "채널" + UniqueSuffix.next());
        return db.queryForObject("SELECT id FROM channel WHERE member_id=?", Long.class, member);
    }

    private MockHttpServletRequestBuilder as(long member, MockHttpServletRequestBuilder request) {
        return request.header("Origin", ORIGIN).with(authentication(UsernamePasswordAuthenticationToken.authenticated(
                new LoginMember(member, Role.STREAMER), null, List.of(new SimpleGrantedAuthority("ROLE_STREAMER")))));
    }

    private MockHttpServletRequestBuilder start(long member, String body) {
        return as(member, post(START).contentType("application/json").content(body));
    }

    private String body(long bytes) {
        return "{\"title\":\"영상\",\"sizeBytes\":" + bytes + "}";
    }

    private UploadTicket ticket(long bytes) throws Exception {
        var result = mvc.perform(start(owner, body(bytes))).andExpect(status().isCreated()).andReturn();
        return json.readValue(result.getResponse().getContentAsByteArray(), UploadTicket.class);
    }

    private void reject(String body, int status, String code) throws Exception {
        mvc.perform(start(owner, body)).andExpect(status().is(status)).andExpect(jsonPath("$.code").value(code));
    }

    private void cancel(long id) throws Exception {
        mvc.perform(as(owner, delete(LIST + "/" + id))).andExpect(status().isNoContent());
    }

    private void finish(long id) throws Exception {
        mvc.perform(as(owner, post(LIST + "/" + id + "/complete"))).andExpect(status().isAccepted());
    }

    private List<String> race(Callable<String> first, Callable<String> second) throws Exception {
        var barrier = new CyclicBarrier(2);
        try (var pool = Executors.newFixedThreadPool(2)) {
            var tasks = List.of(first, second).stream().map(task -> pool.submit(() -> {
                barrier.await(5, TimeUnit.SECONDS);
                return task.call();
            })).toList();
            return List.of(tasks.getFirst().get(30, TimeUnit.SECONDS), tasks.getLast().get(30, TimeUnit.SECONDS));
        }
    }

    private String result(MockHttpServletRequestBuilder request) throws Exception {
        var response = mvc.perform(request).andReturn().getResponse();
        if (response.getStatus() < 400) return String.valueOf(response.getStatus());
        return response.getStatus() + " " + json.readTree(response.getContentAsByteArray()).path("code").asText();
    }

    private long count(String state) {
        return db.queryForObject("SELECT COUNT(*) FROM video WHERE channel_id IN (?,?) AND status=?",
                Long.class, channel, otherChannel, state);
    }

    private String key(long id) {
        return db.queryForObject("SELECT object_name FROM video WHERE id=?", String.class, id);
    }

    private long bytes(long id) {
        return db.queryForObject("SELECT size_bytes FROM video WHERE id=?", Long.class, id);
    }

    private void occupy(long size) {
        db.update("""
                INSERT INTO video(channel_id,kind,status,title,object_name,size_bytes,is_public,published_at,duration_seconds)
                VALUES(?,'UPLOAD','READY','기존 영상',?, ?,1,SYSTIMESTAMP,10)
                """, otherChannel, "videos/" + UniqueSuffix.next() + ".mp4", size);
    }

    private int putBytes(UploadTicket ticket, byte[] file) throws Exception {
        var request = HttpRequest.newBuilder(URI.create(ticket.uploadUrl())).header("Origin", ORIGIN)
                .PUT(HttpRequest.BodyPublishers.ofByteArray(file));
        ticket.headers().forEach(request::header);
        try (var client = HttpClient.newHttpClient()) {
            return client.send(request.build(), HttpResponse.BodyHandlers.discarding()).statusCode();
        }
    }

    private byte[] clip(int seconds, String codec, String audio) throws Exception {
        Path file = Files.createTempFile(root, "clip", ".mp4");
        var args = new java.util.ArrayList<>(List.of("ffmpeg", "-loglevel", "error", "-y", "-f", "lavfi",
                "-i", "color=size=64x64:rate=1", "-t", String.valueOf(seconds), "-c:v", codec));
        if (audio != null) {
            args.addAll(4, List.of("-f", "lavfi", "-i", "anullsrc=r=44100:cl=mono"));
            args.addAll(List.of("-c:a", audio));
        }
        args.add(file.toString());
        Process process = new ProcessBuilder(args).inheritIO().start();
        assertThat(process.waitFor(30, TimeUnit.SECONDS)).isTrue();
        assertThat(process.exitValue()).isZero();
        return Files.readAllBytes(file);
    }

    // 영상(검은색)과 소리는 첫 두 입력이고, 나머지 인자로 트랙을 더한다
    private byte[] tracks(String... options) throws Exception {
        Path file = Files.createTempFile(root, "tracks", ".mp4");
        var args = new java.util.ArrayList<>(List.of("ffmpeg", "-loglevel", "error", "-y",
                "-f", "lavfi", "-i", "color=size=64x64:rate=1", "-f", "lavfi", "-i", "anullsrc=r=44100:cl=mono"));
        args.addAll(List.of(options));
        args.addAll(List.of("-t", "5", "-c:a", "aac", file.toString()));
        Process process = new ProcessBuilder(args).inheritIO().start();
        assertThat(process.waitFor(30, TimeUnit.SECONDS)).isTrue();
        assertThat(process.exitValue()).isZero();
        return Files.readAllBytes(file);
    }

    private Path cover(String format) throws Exception {
        Path file = root.resolve("cover." + format);
        var red = new java.awt.image.BufferedImage(640, 640, java.awt.image.BufferedImage.TYPE_INT_RGB);
        for (int x = 0; x < 640; x++) for (int y = 0; y < 640; y++) red.setRGB(x, y, 0xFF0000);
        assertThat(javax.imageio.ImageIO.write(red, format, file.toFile())).isTrue();
        return file;
    }

    private Path chapterList() throws Exception {
        return Files.writeString(root.resolve("chapters.txt"), """
                ;FFMETADATA1
                [CHAPTER]
                TIMEBASE=1/1
                START=0
                END=2
                title=first
                [CHAPTER]
                TIMEBASE=1/1
                START=2
                END=5
                title=second
                """);
    }

    // 챕터 참조(tref/chap)가 가리키는 트랙 번호를 바꾼다. ffprobe는 챕터로 가리킨 영상 트랙에 attached_pic을 붙인다
    private byte[] chapterReference(byte[] data, int track) {
        String atoms = new String(data, java.nio.charset.StandardCharsets.ISO_8859_1);
        int changed = 0;
        for (int tref = atoms.indexOf("tref"); tref >= 0; tref = atoms.indexOf("tref", tref + 4)) {
            assertThat(atoms.substring(tref + 8, tref + 12)).isEqualTo("chap");
            java.nio.ByteBuffer.wrap(data).putInt(tref + 12, track);
            changed++;
        }
        assertThat(changed).isPositive();
        return data;
    }

    // 트랙마다 "종류 코덱 표지 여부" 한 줄
    private List<String> streams(byte[] data) throws Exception {
        Path file = Files.write(Files.createTempFile(root, "streams", ".mp4"), data);
        var process = new ProcessBuilder("ffprobe", "-v", "error", "-show_streams", "-of", "json", file.toString())
                .redirectError(ProcessBuilder.Redirect.INHERIT).start();
        var found = new java.util.ArrayList<String>();
        for (var stream : json.readTree(process.getInputStream().readAllBytes()).path("streams")) {
            found.add(stream.path("codec_type").asText() + " " + stream.path("codec_name").asText("-") + " "
                    + stream.path("disposition").path("attached_pic").asInt());
        }
        return found;
    }

    private long published(byte[] data) throws Exception {
        long id = send(data).videoId();
        worker.runOnce();
        assertThat(row(id).failureReason()).isNull();
        assertThat(row(id).status()).isEqualTo("READY");
        return id;
    }

    private UploadTicket send(byte[] file) throws Exception {
        var ticket = ticket(file.length);
        assertThat(putBytes(ticket, file)).isEqualTo(200);
        finish(ticket.videoId());
        return ticket;
    }

    private StudioVideo row(long id) {
        return studio.list(owner, 0).items().stream().filter(video -> video.id() == id).findFirst().orElseThrow();
    }

    private void rejected(long id, String reason) {
        String name = key(id);
        worker.runOnce();
        assertThat(row(id).status()).isEqualTo("FAILED");
        assertThat(row(id).failureReason()).isEqualTo(reason);
        assertThat(row(id).retryable()).isFalse();
        assertThat(bytes(id)).isZero();
        assertThat(store.list()).doesNotContainKey(name);
        assertThat(videos.channel(channel, VideoSort.latest, 0).items()).isEmpty();
    }


    @Nested
    class InsertUpload {
        @Test
        @DisplayName("should reject a second UPLOADING row for the same channel even when both inserts bypass the service")
        void uniqueChannel() {
            var request = new UploadRequest("영상", null, List.of(), 1, false);
            mapper.insertUpload(channel, request, VideoQuotaService.newKey(), now);
            org.assertj.core.api.Assertions.assertThatThrownBy(
                    () -> mapper.insertUpload(channel, request, VideoQuotaService.newKey(), now))
                    .isInstanceOf(org.springframework.dao.DuplicateKeyException.class);
            assertThat(count("UPLOADING")).isOne();
        }
    }

    @Nested
    class Start {
        @Test
        @DisplayName("should start a replacement and delete the previous object when both reservations fit")
        void replace() throws Exception {
            var old = ticket(3);
            assertThat(putBytes(old, new byte[3])).isEqualTo(200);
            String original = key(old.videoId());
            mvc.perform(start(owner, "{\"title\":\"교체\",\"sizeBytes\":4,\"replacePrevious\":true}"))
                    .andExpect(status().isCreated()).andExpect(jsonPath("$.videoId").isNumber());
            assertThat(count("UPLOADING")).isOne();
            assertThat(count("DELETING")).isOne();
            assertThat(store.list()).containsKey(original);
            worker.runOnce();
            assertThat(count("DELETING")).isZero();
            assertThat(store.list()).doesNotContainKey(original);
            assertThat(mapper.uploadBytes()).isEqualTo(4);
        }


        @Test
        @DisplayName("should leave the remaining allowance unchanged when the attempt is refused for space or an active upload")
        void refused() throws Exception {
            var first = ticket(1);
            reject(body(1), 409, "VIDEO_UPLOAD_IN_PROGRESS");
            cancel(first.videoId());
            worker.runOnce();
            occupy(1_000_000_000);
            reject(body(1), 409, "VIDEO_STORAGE_FULL");
            assertThat(redis.opsForZSet().size("video:upload:rate:" + channel)).isEqualTo(1L);
        }

        @Test
        void title() throws Exception {
            for (String title : List.of("가", "나".repeat(50))) {
                var response = mvc.perform(start(owner, json.writeValueAsString(java.util.Map.of(
                        "title", " " + title + " ", "sizeBytes", 1)))).andExpect(status().isCreated()).andReturn();
                var ticket = json.readValue(response.getResponse().getContentAsByteArray(), UploadTicket.class);
                assertThat(db.queryForObject("SELECT title FROM video WHERE id=?", String.class, ticket.videoId()))
                        .isEqualTo(title);
                cancel(ticket.videoId());
            }
        }

        @Test
        @DisplayName("should accept 314572800 bytes and reject one more with 400 VIDEO_TOO_LARGE when size crosses 300 MB")
        void upper() throws Exception {
            var ticket = ticket(314572800);
            assertThat(bytes(ticket.videoId())).isEqualTo(314572800);
            reject(body(314572801), 400, "VIDEO_TOO_LARGE");
        }

        @Test
        @DisplayName("should return one 201 and one 409 VIDEO_UPLOAD_IN_PROGRESS when two starts race for one channel")
        void sameChannel() throws Exception {
            var request = (Callable<String>) () -> result(start(owner, body(1)));
            assertThat(race(request, request)).containsExactlyInAnyOrder("201", "409 VIDEO_UPLOAD_IN_PROGRESS");
            assertThat(count("UPLOADING")).isOne();
        }

        @Test
        @DisplayName("should allocate one exact fit and return 409 VIDEO_STORAGE_FULL without evicting existing videos when two channels race for the last slot")
        void lastSlot() throws Exception {
            occupy(999999999);
            assertThat(race(() -> result(start(owner, body(1))), () -> result(start(other, body(1)))))
                    .containsExactlyInAnyOrder("201", "409 VIDEO_STORAGE_FULL");
            assertThat(count("UPLOADING")).isOne();
            assertThat(count("READY")).isOne();
            assertThat(count("DELETING")).isZero();
        }

        @Test
        @DisplayName("should preserve the previous upload and reject replacement when pending deletion leaves the reservation one byte short")
        void replaceFull() throws Exception {
            var old = ticket(1);
            occupy(999999999);
            reject("{\"title\":\"새 영상\",\"sizeBytes\":1,\"replacePrevious\":true}", 409, "VIDEO_STORAGE_FULL");
            assertThat(count("UPLOADING")).isOne();
            assertThat(count("DELETING")).isZero();
            assertThat(db.queryForObject("SELECT status FROM video WHERE id=?", String.class, old.videoId()))
                    .isEqualTo("UPLOADING");
        }

        @Test
        @DisplayName("should allow the tenth start and reject the eleventh with 429 VIDEO_UPLOAD_LIMITED when cancelled and failed starts fall within 24 hours")
        void daily() throws Exception {
            for (int i = 0; i < 9; i++) cancel(ticket(1).videoId());
            long failed = ticket(1).videoId();
            finish(failed);
            for (int i = 0; i < 10; i++) worker.runOnce();
            assertThat(row(failed).failureReason()).isEqualTo("UPLOAD_MISSING");
            reject(body(1), 429, "VIDEO_UPLOAD_LIMITED");
        }

        @Test
        @DisplayName("should count a start at 86399 seconds and release it at 86400 when the rolling limit is reached")
        void rolling() throws Exception {
            var first = ticket(1);
            cancel(first.videoId());
            String key = "video:upload:rate:" + channel;
            var rates = redis.opsForZSet();
            var token = rates.range(key, 0, 0).iterator().next();
            for (int i = 0; i < 9; i++) cancel(ticket(1).videoId());
            rates.add(key, token, redis.getConnectionFactory().getConnection().serverCommands().time() - 86399000);
            reject(body(1), 429, "VIDEO_UPLOAD_LIMITED");
            rates.add(key, token, redis.getConnectionFactory().getConnection().serverCommands().time() - 86400000);
            assertThat(ticket(1).videoId()).isPositive();
        }

        @Test
        @DisplayName("should reject zero bytes and issue a ticket for one byte pending inspection when declared size reaches the lower bound")
        void lower() throws Exception {
            reject(body(0), 400, "INVALID_INPUT");
            assertThat(bytes(ticket(1).videoId())).isOne();
        }

        @Test
        @DisplayName("should reject blank and 51 character titles and invalid metadata with 400 when a streamer starts an upload")
        void invalid() throws Exception {
            for (String title : List.of("  ", "가".repeat(51))) {
                reject(json.writeValueAsString(java.util.Map.of("title", title, "sizeBytes", 1)), 400, "INVALID_INPUT");
            }
            reject("{\"title\":\"영상\",\"sizeBytes\":1,\"tags\":[\"태그\",\"태그\"]}", 400, "TAG_DUPLICATED");
            reject("{\"title\":\"영상\",\"sizeBytes\":1,\"categoryId\":-1}", 400, "CATEGORY_NOT_FOUND");
            reject("{\"title\":\"영상\",\"sizeBytes\":1,\"tags\":[null]}", 400, "INVALID_INPUT");
            assertThat(count("UPLOADING")).isZero();
        }

        @Test
        @DisplayName("should enforce bytes and one active upload while bypassing only frequency when Redis is down")
        void offline() throws Exception {
            doThrow(new RedisConnectionFailureException("offline")).when(redis)
                    .execute(any(org.springframework.data.redis.core.script.RedisScript.class), anyList(), any());
            var active = ticket(1);
            reject(body(1), 409, "VIDEO_UPLOAD_IN_PROGRESS");
            cancel(active.videoId());
            occupy(999999999);
            reject(body(1), 409, "VIDEO_STORAGE_FULL");
        }

        @Test
        void disabled() throws Exception {
            doReturn(false).when(store).configured();
            reject(body(1), 503, "VIDEO_STORE_UNAVAILABLE");
            assertThat(count("UPLOADING")).isZero();
        }

    }

    @Nested
    class Complete {
        @Test
        @DisplayName("should preserve the first completion timestamp and reject completion after cancellation when both orders are forced")
        void firstCompletion() throws Exception {
            long id = ticket(1).videoId();
            finish(id);
            now = base.plusSeconds(1);
            finish(id);
            assertThat(row(id).status()).isEqualTo("PROCESSING");
            assertThat(db.queryForObject("SELECT processing_base_at FROM video WHERE id=?", java.sql.Timestamp.class, id)
                    .toInstant()).isEqualTo(base);
            long cancelled = ticket(1).videoId();
            cancel(cancelled);
            mvc.perform(as(owner, post(LIST + "/" + cancelled + "/complete"))).andExpect(status().isNotFound());
            assertThat(count("DELETING")).isOne();
        }

        @Test
        @DisplayName("should leave PROCESSING untouched when cancellation reaches the update after completion")
        void staleDelete() throws Exception {
            long id = ticket(1).videoId();
            finish(id);
            assertThat(mapper.deleteVideo(id, now)).isZero();
            assertThat(row(id).status()).isEqualTo("PROCESSING");
        }

        @Test
        @DisplayName("should return 202 twice and create one video when two completion notifications race")
        void duplicate() throws Exception {
            var ticket = ticket(1);
            var request = (Callable<String>) () -> result(as(owner, post(LIST + "/" + ticket.videoId() + "/complete")));
            assertThat(race(request, request)).containsExactly("202", "202");
            assertThat(count("PROCESSING")).isOne();
            assertThat(worker.claim(now)).isPresent();
            assertThat(worker.claim(now)).isEmpty();
        }

        @Test
        @DisplayName("should prevent publication after cancellation and keep a single processing job if completion wins when cancellation races with completion")
        void cancelRace() throws Exception {
            long id = ticket(1).videoId();
            var results = race(() -> result(as(owner, post(LIST + "/" + id + "/complete"))),
                    () -> result(as(owner, delete(LIST + "/" + id))));
            if (results.getLast().equals("204")) {
                assertThat(count("DELETING")).isOne();
                worker.runOnce();
                assertThat(count("READY")).isZero();
                assertThat(count("PROCESSING")).isZero();
            } else {
                assertThat(results).containsExactly("202", "409 VIDEO_BUSY");
                assertThat(count("PROCESSING")).isOne();
            }
        }

        @Test
        @DisplayName("should leave the upload untouched with 404 on complete and 204 on delete when another streamer uses its id")
        void foreign() throws Exception {
            long id = ticket(1).videoId();
            mvc.perform(as(other, post(LIST + "/" + id + "/complete"))).andExpect(status().isNotFound())
                    .andExpect(jsonPath("$.code").value("VIDEO_NOT_FOUND"));
            mvc.perform(as(other, delete(LIST + "/" + id))).andExpect(status().isNoContent());
            assertThat(count("UPLOADING")).isOne();
            assertThat(bytes(id)).isOne();
        }

    }

    @Nested
    class ReclaimUploads {
        @Test
        @DisplayName("should free the full reservation within sixty seconds when both servers are saving other videos and the user cancels")
        void cancelled() throws Exception {
            reclaim(false);
        }

        @Test
        @DisplayName("should free the full reservation within sixty seconds when both servers are saving other videos and the upload expires")
        void expired() throws Exception {
            reclaim(true);
        }

        private VideoScheduler server() {
            var saver = new VideoWorker(mapper, replays, clock, cleanup, processor);
            return new VideoScheduler(mock(VideoViewService.class), mock(RecordingService.class),
                    saver, redis, store, cleanup, clock, uploads, mock(ChatLogRound.class));
        }

        private void reclaim(boolean expire) throws Exception {
            var pending = ticket(3);
            assertThat(putBytes(pending, new byte[3])).isEqualTo(200);
            String object = key(pending.videoId());
            if (expire) now = base.plusSeconds(4199);
            for (int i = 0; i < 2; i++) {
                long id = uploads.start(other, new UploadRequest("저장 중", null, null, 1, false)).videoId();
                uploads.complete(other, id);
            }
            occupy(999999995);
            var started = new java.util.concurrent.CountDownLatch(1);
            var saving = new java.util.concurrent.CountDownLatch(2);
            var release = new java.util.concurrent.CountDownLatch(1);
            doAnswer(call -> {
                started.countDown();
                saving.countDown();
                assertThat(release.await(30, TimeUnit.SECONDS)).isTrue();
                return call.callRealMethod();
            }).when(store).size(anyString());
            var first = server();
            var second = server();
            try (var pool = Executors.newFixedThreadPool(2)) {
                var one = pool.submit(first::save);
                try {
                    assertThat(started.await(10, TimeUnit.SECONDS)).isTrue();
                    var two = pool.submit(second::save);
                    assertThat(saving.await(10, TimeUnit.SECONDS)).isTrue();
                    assertThat(count("PROCESSING")).isEqualTo(2);
                    if (expire) now = base.plusSeconds(4200);
                    else cancel(pending.videoId());
                    Instant deadline = now.plusSeconds(60);
                    while (now.isBefore(deadline) && mapper.uploadBytes() == 1000000000) {
                        now = now.plusSeconds(10);
                        race(() -> { first.reclaimUploads(); return "ok"; },
                                () -> { second.reclaimUploads(); return "ok"; });
                    }
                    assertThat(one.isDone()).isFalse();
                    assertThat(two.isDone()).isFalse();
                    assertThat(mapper.uploadBytes()).isEqualTo(999999997);
                    assertThat(store.list()).doesNotContainKey(object);
                    assertThat(ticket(3).videoId()).isNotEqualTo(pending.videoId());
                    verify(store, times(1)).delete(object);
                    release.countDown();
                    two.get(10, TimeUnit.SECONDS);
                } finally {
                    release.countDown();
                }
                one.get(10, TimeUnit.SECONDS);
            }
        }
    }

    @Nested
    class Delete {
        @Test
        @DisplayName("should free the reserved bytes by 60 seconds even with earlier deletions waiting when a full upload is cancelled")
        void queuedCancellation() throws Exception {
            for (int i = 0; i < 12; i++) occupy(1);
            db.update("UPDATE video SET status='DELETING',processing_base_at=?,next_attempt_at=? WHERE channel_id=?",
                    java.sql.Timestamp.from(base.minusSeconds(2)), java.sql.Timestamp.from(base.minusSeconds(1)), otherChannel);
            occupy(999999987);
            long id = ticket(1).videoId();
            cancel(id);
            for (int seconds = 10; seconds <= 60; seconds += 10) {
                now = base.plusSeconds(seconds);
                worker.runOnce();
            }
            assertThat(db.queryForObject("SELECT COUNT(*) FROM video WHERE id=?", Long.class, id)).isZero();
            assertThat(ticket(1).videoId()).isNotEqualTo(id);
        }

        @Test
        @DisplayName("should free the slot and permit restart within sixty seconds when the user cancels or closes the upload screen")
        void cancelActive() throws Exception {
            var old = ticket(3);
            assertThat(putBytes(old, new byte[3])).isEqualTo(200);
            cancel(old.videoId());
            now = base.plusSeconds(10);
            worker.runOnce();
            assertThat(count("DELETING")).isZero();
            assertThat(store.list()).isEmpty();
            assertThat(ticket(3).videoId()).isNotEqualTo(old.videoId());
        }

    }

    @Nested
    class ExpireUploads {
        @Test
        @DisplayName("should keep the slot at 4199 seconds and reclaim it at 4200 when disconnect prevents cancellation")
        void timeout() throws Exception {
            var old = ticket(1);
            uploads.expireUploads(base.plusSeconds(4199));
            assertThat(count("UPLOADING")).isOne();
            now = base.plusSeconds(4200);
            uploads.expireUploads(now);
            assertThat(count("DELETING")).isOne();
            worker.runOnce();
            assertThat(count("DELETING")).isZero();
            assertThat(ticket(1).videoId()).isNotEqualTo(old.videoId());
        }

    }

    @Nested
    class Sweep {
        @Test
        @DisplayName("should remove the late object and retain UPLOAD_MISSING when the first signed PUT finishes after rejection and the clock advances by 24 hours")
        void lateAfterMissing() throws Exception {
            var upload = ticket(3);
            long id = upload.videoId();
            finish(id);
            rejected(id, "UPLOAD_MISSING");
            assertThat(putBytes(upload, new byte[3])).isEqualTo(200);
            assertThat(store.list()).containsKey(key(id));
            cleanup.sweep(base.plusSeconds(86400));
            assertThat(store.list()).doesNotContainKey(key(id));
            assertThat(row(id).failureReason()).isEqualTo("UPLOAD_MISSING");
        }

        @Test
        @DisplayName("should remove a late PUT before 24 hours elapse when the upload was cancelled or expired")
        void beforeDeadline() throws Exception {
            for (boolean automatic : List.of(false, true)) {
                var upload = ticket(2);
                if (automatic) {
                    now = now.plusSeconds(4200);
                    uploads.expireUploads(now);
                } else cancel(upload.videoId());
                worker.runOnce();
                assertThat(putBytes(upload, new byte[2])).isEqualTo(200);
                assertThat(store.list()).hasSize(1);
                cleanup.sweep(now.plusSeconds(86399));
                assertThat(store.list()).isEmpty();
            }
        }

        @Test
        @DisplayName("should delete abandoned objects within 24 hours when a late PUT finishes after explicit or automatic cancellation")
        void late() throws Exception {
            for (boolean automatic : List.of(false, true)) {
                var ticket = ticket(2);
                if (automatic) {
                    now = now.plusSeconds(4200);
                    uploads.expireUploads(now);
                } else cancel(ticket.videoId());
                worker.runOnce();
                assertThat(putBytes(ticket, new byte[2])).isEqualTo(200);
                assertThat(store.list()).hasSize(1);
                cleanup.sweep(now.plusSeconds(10800));
                assertThat(store.list()).isEmpty();
            }
        }

    }

    @Nested
    class Retry {
        @Test
        @DisplayName("should allow retry at 86399 seconds and reject at 86400 without extending the deadline when time is measured from first completion")
        void window() throws Exception {
            long id = ticket(1).videoId();
            finish(id);
            now = base.plusSeconds(86399);
            db.update("UPDATE video SET status='FAILED',failure_reason='STORE_FAILED' WHERE id=?", id);
            studio.retry(owner, id);
            assertThat(row(id).status()).isEqualTo("PROCESSING");
            db.update("UPDATE video SET status='FAILED',failure_reason='STORE_FAILED' WHERE id=?", id);
            now = base.plusSeconds(86400);
            mvc.perform(as(owner, post(LIST + "/" + id + "/retry"))).andExpect(status().isConflict())
                    .andExpect(jsonPath("$.code").value("VIDEO_NOT_RETRYABLE"));
            assertThat(row(id).retryable()).isFalse();
        }

    }

    @Nested
    class ProcessUpload {
        @Test
        @DisplayName("should keep TOO_LARGE without retry and release the reservation when four size checks fail and the fifth worker stops after deleting a 1801 second MP4 before rejectUpload and another worker runs after 301 seconds")
        void interruptedFifthAttempt() throws Exception {
            long id = send(clip(1801, "libx264", null)).videoId();
            String name = key(id);
            doThrow(new IllegalStateException("offline")).doThrow(new IllegalStateException("offline"))
                    .doThrow(new IllegalStateException("offline")).doThrow(new IllegalStateException("offline"))
                    .doCallRealMethod().when(store).size(name);
            for (int seconds : List.of(0, 60, 180, 420)) {
                now = base.plusSeconds(seconds);
                worker.runOnce();
            }
            now = base.plusSeconds(900);
            doAnswer(call -> {
                call.callRealMethod();
                throw new AssertionError("worker interrupted");
            }).doCallRealMethod().when(store).delete(name);
            org.assertj.core.api.Assertions.assertThatThrownBy(worker::runOnce)
                    .isInstanceOf(AssertionError.class).hasMessage("worker interrupted");
            assertThat(store.list()).doesNotContainKey(name);
            assertThat(bytes(id)).isPositive();
            now = now.plusSeconds(301);
            rejected(id, "TOO_LARGE");
        }

        @Test
        @DisplayName("should publish a silent five minute H264 MP4 when the file contains 300 one second moof and mdat pairs")
        void fragments() throws Exception {
            Path file = Files.createTempFile(root, "fragments", ".mp4");
            var process = new ProcessBuilder("ffmpeg", "-loglevel", "error", "-y", "-f", "lavfi",
                    "-i", "color=size=64x64:rate=1", "-t", "300", "-c:v", "libx264", "-g", "1",
                    "-movflags", "frag_keyframe+empty_moov", file.toString()).inheritIO().start();
            assertThat(process.waitFor(30, TimeUnit.SECONDS)).isTrue();
            assertThat(process.exitValue()).isZero();
            byte[] data = Files.readAllBytes(file);
            String atoms = new String(data, java.nio.charset.StandardCharsets.ISO_8859_1);
            assertThat(atoms.split("moof")).hasSize(301);
            assertThat(atoms.split("mdat")).hasSize(301);
            long id = send(data).videoId();
            worker.runOnce();
            assertThat(row(id).status()).isEqualTo("READY");
            assertThat(row(id).durationSeconds()).isEqualTo(300);
            assertThat(row(id).isPublic()).isTrue();
        }

        @Test
        @DisplayName("should keep TOO_LARGE and release the reservation when the first worker stops after deleting a 1801 second MP4 before rejectUpload and another claims it after 301 seconds")
        void interruptedRejection() throws Exception {
            long id = send(clip(1801, "libx264", null)).videoId();
            String name = key(id);
            doAnswer(call -> {
                call.callRealMethod();
                throw new AssertionError("worker interrupted");
            }).doCallRealMethod().when(store).delete(name);
            org.assertj.core.api.Assertions.assertThatThrownBy(worker::runOnce)
                    .isInstanceOf(AssertionError.class).hasMessage("worker interrupted");
            assertThat(store.list()).doesNotContainKey(name);
            assertThat(bytes(id)).isPositive();
            now = base.plusSeconds(301);
            rejected(id, "TOO_LARGE");
        }

        @Test
        @DisplayName("should preserve the object and offer retry after five storage failures when ffprobe loses the connection after the size check")
        void probeOffline() throws Exception {
            byte[] file = clip(5, "libx264", null);
            long id = send(file).videoId();
            var server = com.sun.net.httpserver.HttpServer.create(new java.net.InetSocketAddress("127.0.0.1", 0), 0);
            var failures = new java.util.concurrent.atomic.AtomicInteger();
            server.createContext("/", exchange -> {
                try (exchange) {
                    String range = exchange.getRequestHeaders().getFirst("Range");
                    if (range == null || range.endsWith("-")) {
                        failures.incrementAndGet();
                        exchange.sendResponseHeaders(503, -1);
                        return;
                    }
                    String[] bounds = range.substring(6).split("-");
                    int from = Integer.parseInt(bounds[0]);
                    int to = Integer.parseInt(bounds[1]);
                    exchange.getResponseHeaders().set("Content-Range", "bytes " + from + "-" + to + "/" + file.length);
                    exchange.sendResponseHeaders(206, to - from + 1);
                    exchange.getResponseBody().write(file, from, to - from + 1);
                }
            });
            server.start();
            try {
                var url = new SignedUrl("http://127.0.0.1:" + server.getAddress().getPort() + "/", base.plusSeconds(3600));
                doReturn(url).when(store).signForInspection(key(id));
                for (int seconds : List.of(0, 60, 180, 420, 900)) {
                    now = base.plusSeconds(seconds);
                    worker.runOnce();
                }
                assertThat(failures).hasValue(5);
                assertThat(row(id).failureReason()).isEqualTo("STORE_FAILED");
                assertThat(row(id).retryable()).isTrue();
                assertThat(store.list()).containsKey(key(id));
                assertThat(bytes(id)).isEqualTo(file.length);
                doCallRealMethod().when(store).signForInspection(key(id));
                studio.retry(owner, id);
                worker.runOnce();
                assertThat(row(id).status()).isEqualTo("READY");
            } finally {
                server.stop(0);
            }
        }

        @Test
        @DisplayName("should publish a silent MP4 when H264 has no audio track")
        void silent() throws Exception {
            var ticket = send(clip(120, "libx264", null));
            assertThat(videos.channel(channel, VideoSort.latest, 0).items()).isEmpty();
            worker.runOnce();
            assertThat(row(ticket.videoId()).status()).isEqualTo("READY");
            assertThat(row(ticket.videoId()).durationSeconds()).isEqualTo(120);
            assertThat(row(ticket.videoId()).isPublic()).isTrue();
        }

        @Test
        @DisplayName("should publish at 1800 seconds and reject at 1801 with TOO_LARGE when duration crosses thirty minutes")
        void duration() throws Exception {
            var exact = send(clip(1800, "libx264", null));
            worker.runOnce();
            assertThat(row(exact.videoId()).durationSeconds()).isEqualTo(1800);
            assertThat(row(exact.videoId()).status()).isEqualTo("READY");
            var over = send(clip(1801, "libx264", null));
            String name = key(over.videoId());
            worker.runOnce();
            assertThat(row(over.videoId()).failureReason()).isEqualTo("TOO_LARGE");
            assertThat(bytes(over.videoId())).isZero();
            assertThat(store.list()).doesNotContainKey(name);
        }

        @Test
        @DisplayName("should preserve the verified playback bytes when a second PUT uses the original ticket after publication")
        void immutable() throws Exception {
            byte[] original = clip(120, "libx264", "aac");
            var ticket = send(original);
            worker.runOnce();
            var detail = videos.detail(ticket.videoId(), null);
            assertThat(detail.video().kind()).isEqualTo(VideoKind.UPLOAD);
            assertThat(detail.video().durationSeconds()).isEqualTo(120);
            assertThat(detail.video().imageName()).isNotNull();
            assertThat(putBytes(ticket, new byte[original.length])).isEqualTo(412);
            try (var client = HttpClient.newHttpClient()) {
                var response = client.send(HttpRequest.newBuilder(URI.create(detail.playbackUrl())).build(),
                        HttpResponse.BodyHandlers.ofByteArray());
                assertThat(response.body()).isEqualTo(original);
            }
        }

        @Test
        @DisplayName("should reject renamed files non H264 video and non AAC audio with INVALID_FORMAT when format inspection completes")
        void formats() throws Exception {
            for (byte[] data : List.of("renamed".getBytes(), clip(5, "mpeg4", null), clip(5, "libx264", "mp3"))) {
                rejected(send(data).videoId(), "INVALID_FORMAT");
            }
        }

        @Test
        @DisplayName("should publish the video when a timecode track is included")
        void timecode() throws Exception {
            byte[] data = tracks("-c:v", "libx264", "-timecode", "00:00:00:00", "-write_tmcd", "1");
            assertThat(streams(data)).containsExactly("video h264 0", "audio aac 0", "data - 0");
            assertThat(new String(data, java.nio.charset.StandardCharsets.ISO_8859_1)).contains("tmcd");
            published(data);
        }

        @Test
        @DisplayName("should publish the video when a subtitle track is included")
        void subtitle() throws Exception {
            Path text = Files.writeString(root.resolve("subtitle.srt"), "1\n00:00:00,000 --> 00:00:02,000\n자막\n");
            byte[] data = tracks("-i", text.toString(), "-map", "0", "-map", "1", "-map", "2",
                    "-c:v", "libx264", "-c:s", "mov_text");
            assertThat(streams(data)).containsExactly("video h264 0", "audio aac 0", "subtitle mov_text 0");
            published(data);
        }

        @Test
        @DisplayName("should publish the video when a chapter track is included")
        void chapters() throws Exception {
            byte[] data = tracks("-i", chapterList().toString(), "-map", "0", "-map", "1", "-map_chapters", "2",
                    "-c:v", "libx264");
            assertThat(streams(data)).containsExactly("video h264 0", "audio aac 0", "data bin_data 0");
            published(data);
        }

        @Test
        @DisplayName("should publish the video with a thumbnail taken from the video when a cover picture is included")
        void coverPicture() throws Exception {
            for (String format : List.of("png", "jpg", "bmp")) {
                byte[] data = tracks("-i", cover(format).toString(), "-map", "0", "-map", "1", "-map", "2",
                        "-c:v:0", "libx264", "-c:v:1", "copy", "-disposition:v:1", "attached_pic");
                String codec = format.equals("jpg") ? "mjpeg" : format;
                assertThat(streams(data)).containsExactly("video h264 0", "audio aac 0", "video " + codec + " 1");
                long id = published(data);
                String name = videos.detail(id, null).video().imageName();
                var image = javax.imageio.ImageIO.read(root.resolve("images").resolve(name).toFile());
                var color = new java.awt.Color(image.getRGB(image.getWidth() / 2, image.getHeight() / 2));
                assertThat(color.getRed()).isLessThan(50);
            }
        }

        @Test
        @DisplayName("should reject with INVALID_FORMAT when a cover picture and audio have no video")
        void coverPictureOnly() throws Exception {
            byte[] data = tracks("-i", cover("png").toString(), "-map", "1", "-map", "2",
                    "-c:v", "copy", "-disposition:v:0", "attached_pic");
            assertThat(streams(data)).containsExactly("audio aac 0", "video png 1");
            rejected(send(data).videoId(), "INVALID_FORMAT");
        }

        @Test
        @DisplayName("should reject with INVALID_FORMAT when a second video that is not a cover picture is not H264")
        void secondVideo() throws Exception {
            for (String codec : List.of("mpeg4", "mjpeg")) {
                byte[] data = tracks("-map", "0", "-map", "0", "-map", "1", "-c:v:0", "libx264", "-c:v:1", codec,
                        "-pix_fmt:v:1", codec.equals("mjpeg") ? "yuvj420p" : "yuv420p");
                assertThat(streams(data)).containsExactly("video h264 0", "video " + codec + " 0", "audio aac 0");
                rejected(send(data).videoId(), "INVALID_FORMAT");
            }
        }

        @Test
        @DisplayName("should reject with INVALID_FORMAT when a track marked as an attached picture is an HEVC video")
        void markedHevc() throws Exception {
            byte[] data = chapterReference(tracks("-i", chapterList().toString(), "-map", "0", "-map", "0", "-map", "1",
                    "-map_chapters", "2", "-c:v:0", "libx264", "-c:v:1", "libx265", "-x265-params", "log-level=error"), 2);
            assertThat(streams(data)).startsWith("video h264 0", "video hevc 1", "audio aac 0");
            rejected(send(data).videoId(), "INVALID_FORMAT");
        }

        @Test
        @DisplayName("should publish when the only H264 video is marked as an attached picture")
        void markedH264() throws Exception {
            byte[] data = chapterReference(tracks("-i", chapterList().toString(), "-map", "0", "-map", "1",
                    "-map_chapters", "2", "-c:v", "libx264"), 1);
            assertThat(streams(data)).startsWith("video h264 1", "audio aac 0");
            long id = published(data);
            assertThat(videos.detail(id, null).video().imageName()).isNotNull();
        }

        @Test
        @DisplayName("should reject with INVALID_FORMAT when only the timecode track references another file")
        void timecodeReference() throws Exception {
            byte[] input = tracks("-c:v", "libx264", "-timecode", "00:00:00:00", "-write_tmcd", "1");
            String atoms = new String(input, java.nio.charset.StandardCharsets.ISO_8859_1);
            int url = atoms.lastIndexOf("url ");
            assertThat(atoms.lastIndexOf("trak", url)).isGreaterThan(atoms.lastIndexOf("soun"));
            byte[] reference = (root.resolve("private.mp4").toUri() + "\0").getBytes(java.nio.charset.StandardCharsets.UTF_8);
            input[url + 7] = 0;
            var changed = java.nio.ByteBuffer.allocate(input.length + reference.length);
            changed.put(input, 0, url + 8).put(reference).put(input, url + 8, input.length - url - 8);
            for (String atom : List.of("moov", "trak", "mdia", "minf", "dinf", "dref", "url ")) {
                int offset = atoms.lastIndexOf(atom, url) - 4;
                changed.putInt(offset, changed.getInt(offset) + reference.length);
            }
            assertThat(streams(changed.array())).containsExactly("video h264 0", "audio aac 0", "data - 0");
            rejected(send(changed.array()).videoId(), "INVALID_FORMAT");
        }

        @Test
        @DisplayName("should mark UNREADABLE on length mismatch and TOO_LARGE above the maximum when storage accepted a different byte count")
        void size() throws Exception {
            for (long actual : List.of(2L, 314572801L)) {
                long id = send(new byte[1]).videoId();
                doReturn(actual).when(store).size(key(id));
                rejected(id, actual == 2 ? "UNREADABLE" : "TOO_LARGE");
            }
        }

        @Test
        @DisplayName("should reject without reading external URLs or local files when an input references another resource during probe or thumbnail extraction")
        void references() throws Exception {
            var server = com.sun.net.httpserver.HttpServer.create(new java.net.InetSocketAddress("127.0.0.1", 0), 0);
            var reads = new java.util.concurrent.atomic.AtomicInteger();
            server.createContext("/", exchange -> {
                reads.incrementAndGet();
                exchange.sendResponseHeaders(404, -1);
                exchange.close();
            });
            server.start();
            try {
                for (String target : List.of("http://127.0.0.1:" + server.getAddress().getPort() + "/file",
                        root.resolve("private.mp4").toUri().toString())) {
                    byte[] input = clip(5, "libx264", null);
                    int url = new String(input, java.nio.charset.StandardCharsets.ISO_8859_1).indexOf("url ");
                    assertThat(url).isPositive();
                    input[url + 7] = 0;
                    byte[] reference = target.getBytes(java.nio.charset.StandardCharsets.UTF_8);
                    var changed = java.nio.ByteBuffer.allocate(input.length + reference.length + 1);
                    changed.put(input, 0, url + 8).put(reference).put((byte) 0).put(input, url + 8, input.length - url - 8);
                    for (String atom : List.of("moov", "trak", "mdia", "minf", "dinf", "dref", "url ")) {
                        int offset = new String(input, java.nio.charset.StandardCharsets.ISO_8859_1).indexOf(atom) - 4;
                        changed.putInt(offset, changed.getInt(offset) + reference.length + 1);
                    }
                    rejected(send(changed.array()).videoId(), "INVALID_FORMAT");
                }
                assertThat(reads.get()).isZero();
            } finally {
                server.stop(0);
            }
        }

        @Test
        @DisplayName("should show 저장하지 못했습니다. 다시 시도해 주세요 after five failures and publish on retry when storage recovers before the deadline")
        void retry() throws Exception {
            long id = send(clip(5, "libx264", null)).videoId();
            doThrow(new IllegalStateException("offline")).doThrow(new IllegalStateException("offline"))
                    .doThrow(new IllegalStateException("offline")).doThrow(new IllegalStateException("offline"))
                    .doThrow(new IllegalStateException("offline")).doCallRealMethod().when(store).size(key(id));
            for (int seconds : List.of(0, 60, 180, 420, 900)) {
                now = base.plusSeconds(seconds);
                worker.runOnce();
            }
            assertThat(row(id).failureReason()).isEqualTo("STORE_FAILED");
            assertThat(row(id).retryable()).isTrue();
            assertThat(bytes(id)).isPositive();
            studio.retry(owner, id);
            worker.runOnce();
            assertThat(row(id).status()).isEqualTo("READY");
            assertThat(row(id).isPublic()).isTrue();
        }

        @Test
        void missing() throws Exception {
            long id = ticket(1).videoId();
            finish(id);
            rejected(id, "UPLOAD_MISSING");
        }

    }

    @Nested
    class ReserveUpload {
        @Test
        @DisplayName("should wait for double space then release the original reservation after deletion when conditional PUT is unsupported and the copy initially cannot fit")
        void copy() throws Exception {
            byte[] data = clip(5, "libx264", null);
            var ticket = send(data);
            long id = ticket.videoId();
            String original = key(id);
            occupy(1_000_000_000L - data.length * 2L + 1);
            var claim = worker.claim(now).orElseThrow();
            processor.copy(claim);
            assertThat(row(id).status()).isEqualTo("PROCESSING");
            assertThat(bytes(id)).isEqualTo(data.length);
            assertThat(db.queryForObject("SELECT attempts FROM video WHERE id=?", Integer.class, id)).isZero();
            assertThat(store.list()).containsOnlyKeys(original);
            db.update("UPDATE video SET size_bytes=size_bytes-1 WHERE channel_id=?", otherChannel);
            now = base.plusSeconds(10);
            processor.copy(worker.claim(now).orElseThrow());
            assertThat(row(id).status()).isEqualTo("READY");
            assertThat(key(id)).isNotEqualTo(original);
            assertThat(store.list()).containsOnlyKeys(key(id));
            assertThat(bytes(id)).isEqualTo(data.length);
        }

    }

    @Nested
    class PutVideo {
        @Test
        @DisplayName("should deny other origins and allow signed PUT and range GET from the app when the browser checks storage access")
        void cors() throws Exception {
            var ticket = ticket(4);
            assertThat(ticket.headers()).containsEntry("If-None-Match", "*").containsEntry("Content-Type", "video/mp4");
            assertThat(ticket.headers()).doesNotContainKey("Content-Length");
            assertThat(putBytes(ticket, new byte[5])).isEqualTo(403);
            assertThat(putBytes(ticket, new byte[4])).isEqualTo(200);
            var get = store.signGet(key(ticket.videoId()));
            try (var client = HttpClient.newHttpClient()) {
                for (String origin : List.of(ORIGIN, "https://example.invalid")) {
                    var request = HttpRequest.newBuilder(URI.create(ticket.uploadUrl())).header("Origin", origin)
                            .header("Access-Control-Request-Method", "PUT")
                            .header("Access-Control-Request-Headers", "content-type,if-none-match")
                            .method("OPTIONS", HttpRequest.BodyPublishers.noBody()).build();
                    var response = client.send(request, HttpResponse.BodyHandlers.discarding());
                    var allowed = response.headers().firstValue("Access-Control-Allow-Origin");
                    if (origin.equals(ORIGIN)) {
                        assertThat(allowed).contains(ORIGIN);
                        assertThat(response.headers().firstValue("Access-Control-Allow-Methods").orElseThrow())
                                .contains("PUT");
                    } else assertThat(allowed).isEmpty();
                }
                var request = HttpRequest.newBuilder(URI.create(get.url())).header("Origin", ORIGIN)
                        .header("Range", "bytes=0-1").build();
                var response = client.send(request, HttpResponse.BodyHandlers.ofByteArray());
                assertThat(response.statusCode()).isEqualTo(206);
                assertThat(response.body()).hasSize(2);
                assertThat(response.headers().firstValue("Access-Control-Allow-Origin")).contains(ORIGIN);
            }
        }

    }
}
