package com.livestream.video;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.livestream.TestcontainersConfiguration;
import com.livestream.UniqueSuffix;
import com.livestream.broadcast.BroadcastService;
import com.livestream.broadcast.MediaMtxClient;
import com.livestream.chat.ChatService;
import com.livestream.donation.DonationService;
import com.livestream.member.LoginMember;
import com.livestream.member.MemberService;
import com.livestream.member.Role;
import com.livestream.member.SignUpRequest;
import java.io.InputStream;
import java.io.RandomAccessFile;
import java.io.UncheckedIOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.MockedConstruction;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.context.annotation.Import;
import org.springframework.dao.DataAccessException;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.session.Session;
import org.springframework.session.SessionRepository;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.support.TransactionCallback;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.util.FileSystemUtils;
import org.springframework.web.client.RestClient;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.images.builder.Transferable;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

@SpringBootTest
@AutoConfigureMockMvc
@Import(TestcontainersConfiguration.class)
@Testcontainers
class VideoIntegrationTest {
    @TempDir static Path root;
    @Container static final GenericContainer<?> media = new GenericContainer<>("bluenviron/mediamtx:1.21.4-ffmpeg")
            .withCopyToContainer(Transferable.of("""
                    api: true
                    authInternalUsers:
                      - user: any
                        permissions:
                          - action: api
                    paths:
                      all_others:
                    """), "/mediamtx.yml")
            .withExposedPorts(9997);
    @Container static final GenericContainer<?> storage = new GenericContainer<>("chrislusf/seaweedfs:4.59")
            .withEnv("AWS_ACCESS_KEY_ID", "check193")
            .withEnv("AWS_SECRET_ACCESS_KEY", "check193-pass")
            .withCommand("mini", "-dir=/data", "-bucket=videos", "-master.telemetry=false")
            .withExposedPorts(8333)
            .waitingFor(Wait.forHttp("/").forStatusCode(403));

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry properties) {
        properties.add("app.mediamtx.api-url", VideoIntegrationTest::mediaUrl);
        properties.add("app.video.endpoint", VideoIntegrationTest::storageUrl);
        properties.add("app.video.browser-endpoint", () -> storageUrl().replace("localhost", "127.0.0.1"));
        properties.add("app.video.bucket", () -> "videos");
        properties.add("app.video.access-key", () -> "check193");
        properties.add("app.video.secret-key", () -> "check193-pass");
        properties.add("app.video.recordings", () -> root.resolve("recordings"));
        properties.add("app.video.images", () -> root.resolve("images"));
    }

    private static String mediaUrl() {
        return "http://" + media.getHost() + ":" + media.getMappedPort(9997);
    }

    private static String storageUrl() {
        return "http://" + storage.getHost() + ":" + storage.getMappedPort(8333);
    }

    @Autowired JdbcTemplate db;
    @Autowired MockMvc mvc;
    @Autowired MemberService members;
    @Autowired DonationService donations;
    @Autowired ChatService chat;
    @Autowired SessionRepository<? extends Session> sessions;

    private static <S extends Session> S open(SessionRepository<S> sessions) {
        S session = sessions.createSession();
        sessions.save(session);
        return session;
    }
    @Autowired BroadcastService broadcasts;
    @Autowired VideoWorker worker;
    @Autowired VideoQuotaService quota;
    @Autowired VideoCleanup cleanup;
    @Autowired ReplayProcessor processor;
    @Autowired UploadProcessor uploads;
    @Autowired VideoMapper mapper;
    @Autowired MediaMtxClient mediaClient;
    @Autowired VideoConfiguration.Settings settings;
    @Autowired TransactionTemplate tx;
    @Autowired ChatArchive archive;
    @MockitoSpyBean RecordingService recordings;
    @MockitoSpyBean VideoStore store;
    @MockitoBean Clock clock;

    private long owner;
    private long channel;
    private VideoTestFixtures fixtures;
    private long broadcast;
    private Instant now;
    private RestClient mtx;

    @BeforeEach
    void setup() {
        fixtures = new VideoTestFixtures(db);
        now = Instant.now().truncatedTo(ChronoUnit.MILLIS);
        when(clock.instant()).thenAnswer(call -> now);
        mtx = RestClient.create(mediaUrl());
        owner = signUp();
        db.update("INSERT INTO channel(member_id,name,title) VALUES(?,?,'첫방송')", owner, "영상" + UniqueSuffix.next());
        channel = db.queryForObject("SELECT id FROM channel WHERE member_id=?", Long.class, owner);
    }

    @AfterEach
    void cleanup() throws Exception {
        fixtures.restore();
        db.update("UPDATE broadcast SET ended_at=SYSTIMESTAMP WHERE channel_id=? AND ended_at IS NULL", channel);
        if (db.queryForObject("SELECT COUNT(*) FROM user_tables WHERE table_name='VIDEO'", Integer.class) > 0) {
            db.update("DELETE FROM chat_message WHERE video_id IN (SELECT id FROM video WHERE channel_id=?)", channel);
            db.update("DELETE FROM video_tag WHERE video_id IN (SELECT id FROM video WHERE channel_id=?)", channel);
            db.update("DELETE FROM video WHERE channel_id=?", channel);
        }
        FileSystemUtils.deleteRecursively(root.resolve("recordings"));
    }

    private long signUp() {
        return members.signUp(new SignUpRequest("v" + UniqueSuffix.next() + "@example.com",
                "abcd1234", "영상" + UniqueSuffix.next())).id();
    }

    private void start() {
        broadcasts.onAvailable("live/" + channel);
        broadcast = db.queryForObject("SELECT id FROM broadcast WHERE channel_id=? AND ended_at IS NULL",
                Long.class, channel);
        verify(recordings).started(broadcast);
    }

    private Path folder() {
        return root.resolve("recordings/" + broadcast);
    }

    private Path clip(int seconds, String fileName) throws Exception {
        Path file = Files.createDirectories(folder().resolve("live/" + channel)).resolve(fileName);
        Process process = new ProcessBuilder("ffmpeg", "-loglevel", "error", "-f", "lavfi", "-i",
                "color=size=64x64:rate=1", "-t", String.valueOf(seconds), "-c:v", "libx264",
                "-movflags", "frag_keyframe+empty_moov", file.toString()).inheritIO().start();
        assertThat(process.waitFor(30, TimeUnit.SECONDS)).isTrue();
        assertThat(process.exitValue()).isZero();
        return file;
    }

    private void finish(int seconds) {
        db.update("UPDATE broadcast SET started_at=?,ended_at=? WHERE id=?",
                Timestamp.from(now.minusSeconds(seconds)), Timestamp.from(now), broadcast);
    }

    private void prepare(int seconds) throws Exception {
        start();
        clip(seconds, "1700000000-123456.mp4");
        finish(seconds);
        recordings.ended(broadcast);
        now = now.plusSeconds(10);
    }

    private String field(String column) {
        return db.queryForObject("SELECT " + column + " FROM video WHERE broadcast_id=?", String.class, broadcast);
    }

    private long id() {
        return Long.parseLong(field("id"));
    }

    private String paths() {
        var paths = new StringBuilder();
        int page = 0;
        com.fasterxml.jackson.databind.JsonNode response;
        do {
            response = mtx.get().uri("/v3/config/paths/list?page={page}", page++)
                    .retrieve().body(com.fasterxml.jackson.databind.JsonNode.class);
            paths.append(response.required("items"));
        } while (page < response.required("pageCount").asInt());
        return paths.toString();
    }

    private void checkLive() throws Exception {
        mvc.perform(get("/api/channels/" + channel)).andExpect(status().isOk())
                .andExpect(jsonPath("$.live").value(true));
    }

    @Nested
    class Started {
        @Test
        @DisplayName("should preserve live viewing without recording paths or video rows when the real store is built with empty settings (AC 4)")
        void missingSettings() throws Exception {
            var empty = new VideoConfiguration.Settings("", "", "", "", "", settings.recordings(), settings.images());
            var disabled = new S3VideoStore(empty);
            var service = new RecordingService(mediaClient, disabled, mapper, tx, clock, empty, quota);
            doAnswer(call -> {
                service.started(call.getArgument(0));
                return null;
            }).when(recordings).started(anyLong());
            start();
            checkLive();
            assertThat(disabled.configured()).isFalse();
            assertThat(paths()).doesNotContain("/recordings/" + broadcast + "/");
            broadcasts.onUnavailable("live/" + channel);
            service.ended(broadcast);
            assertThat(field("COUNT(*)")).isEqualTo("0");
            assertThat(folder()).doesNotExist();
        }

        @Test
        @DisplayName("should create no row or file and preserve live viewing when setting is NONE or null or demo or storage configuration is missing")
        void exclusions() throws Exception {
            start();
            broadcasts.onUnavailable("live/" + channel);
            for (String setting : List.of("NONE", "demo", "null", "disabled")) {
                db.update("UPDATE channel SET replay_setting=?,demo=? WHERE id=?",
                        setting.equals("NONE") ? "NONE" : "AUTO", setting.equals("demo") ? 1 : 0, channel);
                if (setting.equals("null")) {
                    db.update("INSERT INTO broadcast(channel_id) VALUES (?)", channel);
                    broadcast = db.queryForObject("SELECT id FROM broadcast WHERE channel_id=? AND ended_at IS NULL",
                            Long.class, channel);
                    recordings.started(broadcast);
                } else {
                    doReturn(!setting.equals("disabled")).when(store).configured();
                    start();
                }
                checkLive();
                assertThat(paths()).doesNotContain("/recordings/" + broadcast + "/");
                broadcasts.onUnavailable("live/" + channel);
                assertThat(folder()).doesNotExist();
                assertThat(field("COUNT(*)")).isEqualTo("0");
            }
        }

        @Test
        @DisplayName("should preserve live viewing chat and donations when recording setup fails")
        void unavailableRecorder() throws Exception {
            doThrow(new IllegalStateException("recording unavailable")).when(recordings).started(anyLong());
            start();
            checkLive();
            long donor = signUp();
            Session session = open(sessions);
            Object result = chat.send(channel, donor, session.getId(), "메시지", false);
            assertThat(result.toString()).isEqualTo("SENT");
            db.update("INSERT INTO point_account(member_id,type,balance) VALUES(?,'HOLD',100)", donor);
            assertThat(donations.donate(donor, channel, 100, "후원").balance()).isZero();
        }
    }

    @Nested
    class Reconcile {
        @Test
        @DisplayName("should restore the correct recording within one round when start was missed or MediaMTX lost its configuration")
        void recover() {
            db.update("INSERT INTO broadcast(channel_id) VALUES(?)", channel);
            broadcast = db.queryForObject("SELECT id FROM broadcast WHERE channel_id=?", Long.class, channel);
            recordings.reconcile();
            db.update("UPDATE broadcast SET replay_setting='AUTO' WHERE id=?", broadcast);
            recordings.reconcile();
            String path = "/recordings/" + broadcast + "/%path/%s-%f";
            assertThat(paths()).contains(path);
            mtx.delete().uri("/v3/config/paths/delete/live/" + channel).retrieve().toBodilessEntity();
            recordings.reconcile();
            assertThat(paths()).contains(path);
            assertThat(field("COUNT(*)")).isEqualTo("1");
        }

        @Test
        @DisplayName("should begin saving once when the end event was missed")
        void recoverEnd() {
            start();
            finish(60);
            recordings.reconcile();
            recordings.reconcile();
            assertThat(field("status")).isEqualTo("PROCESSING");
            assertThat(field("COUNT(*)")).isEqualTo("1");
        }

        @Test
        @DisplayName("should keep recording at 1799 seconds and stop only recording at 1800 when size stays below the limit")
        void duration() throws Exception {
            start();
            now = now.plusSeconds(1799);
            recordings.reconcile();
            assertThat(paths()).contains("/recordings/" + broadcast + "/");
            now = now.plusSeconds(1);
            verifyStop();
        }

        @Test
        @DisplayName("should keep recording at 1499999999 bytes and stop only recording at 1500000000 when time stays below the limit")
        void bytes() throws Exception {
            start();
            try (var f = new RandomAccessFile(Files.createDirectories(folder()).resolve("file.mp4").toFile(), "rw")) {
                f.setLength(1499999999L);
                recordings.reconcile();
                assertThat(paths()).contains("/recordings/" + broadcast + "/");
                f.setLength(1500000000L);
                verifyStop();
            }
        }

        private void verifyStop() throws Exception {
            recordings.reconcile();
            recordings.reconcile();
            assertThat(paths()).doesNotContain("/recordings/" + broadcast + "/");
            assertThat(field("partial")).isEqualTo("1");
            checkLive();
        }

        @Test
        @DisplayName("should leave the new path recording and keep distinct broadcast ids when the previous stream stops late after reconnect")
        void reconnect() {
            start();
            long previous = broadcast;
            finish(61);
            start();
            recordings.ended(previous);
            assertThat(paths()).contains("/recordings/" + broadcast + "/");
            assertThat(broadcast).isNotEqualTo(previous);
            assertThat(field("status")).isEqualTo("RECORDING");
        }
    }

    @Nested
    class Ended {
        @Test
        @DisplayName("should reject chat as BROADCAST_ENDED when a latch blocks the recording path lookup after the broadcast end commits and a viewer sends before release")
        void chatWhileStopping() throws Exception {
            start();
            long viewer = signUp();
            Session session = open(sessions);
            Object before = chat.send(channel, viewer, session.getId(), "방송 중", false);
            assertThat(before).extracting("code").hasToString("SENT");
            var reading = new CountDownLatch(1);
            var release = new CountDownLatch(1);
            var delayed = spy(mediaClient);
            doAnswer(call -> {
                reading.countDown();
                assertThat(release.await(10, TimeUnit.SECONDS)).isTrue();
                return call.callRealMethod();
            }).when(delayed).recordingPaths();
            var listener = new RecordingService(delayed, store, mapper, tx, clock, settings, quota);
            doAnswer(call -> {
                listener.ended(broadcast);
                return null;
            }).when(recordings).ended(broadcast);
            try (var pool = Executors.newSingleThreadExecutor()) {
                var ending = pool.submit(() -> broadcasts.onUnavailable("live/" + channel));
                try {
                    assertThat(reading.await(10, TimeUnit.SECONDS)).isTrue();
                    assertThat(db.queryForObject("SELECT ended_at FROM broadcast WHERE id=?", Timestamp.class, broadcast))
                            .isNotNull();
                    Object after = chat.send(channel, viewer, session.getId(), "종료 후", false);
                    assertThat(after).extracting("code").hasToString("BROADCAST_ENDED");
                } finally {
                    release.countDown();
                }
                ending.get(10, TimeUnit.SECONDS);
            }
        }

        @Test
        @DisplayName("should retain the new recording when the new stream replaces the path between the previous ownership read and stop request (AC 6)")
        void overlappingReconnect() throws Exception {
            start();
            long previous = broadcast;
            finish(61);
            var read = new CountDownLatch(1);
            var replaced = new CountDownLatch(1);
            var delayed = spy(mediaClient);
            doAnswer(call -> {
                var snapshot = mediaClient.recordingPaths();
                assertThat(snapshot.get(channel)).startsWith("/recordings/" + previous + "/");
                read.countDown();
                assertThat(replaced.await(10, TimeUnit.SECONDS)).isTrue();
                return snapshot;
            }).doCallRealMethod().when(delayed).recordingPaths();
            var other = new RecordingService(delayed, store, mapper, tx, clock, settings, quota);
            try (var pool = Executors.newSingleThreadExecutor()) {
                var ending = pool.submit(() -> other.ended(previous));
                try {
                    assertThat(read.await(10, TimeUnit.SECONDS)).isTrue();
                    start();
                    assertThat(broadcast).isNotEqualTo(previous);
                    assertThat(paths()).contains("/recordings/" + broadcast + "/");
                } finally {
                    replaced.countDown();
                }
                ending.get(10, TimeUnit.SECONDS);
            }
            assertThat(paths()).contains("/recordings/" + broadcast + "/");
            verify(delayed, never()).stopRecording(channel);
        }

        @Test
        @DisplayName("should retain end time title category and tags when channel metadata changes during and after the broadcast")
        void snapshot() {
            start();
            db.update("UPDATE channel SET title='종료제목',category_id=2 WHERE id=?", channel);
            db.update("INSERT INTO channel_tag(channel_id,sort_order,name) VALUES(?,1,'종료태그')", channel);
            broadcasts.onUnavailable("live/" + channel);
            db.update("UPDATE channel SET title='나중',category_id=3 WHERE id=?", channel);
            db.update("UPDATE channel_tag SET name='다른태그' WHERE channel_id=?", channel);
            recordings.ended(broadcast);
            assertThat(field("title")).isEqualTo("종료제목");
            assertThat(field("category_id")).isEqualTo("2");
            assertThat(db.queryForObject("SELECT name FROM video_tag WHERE video_id=?", String.class, id()))
                    .isEqualTo("종료태그");
        }
    }

    @Nested
    class RunOnce {
        @Test
        @DisplayName("should retain the chosen filename time and separate recording start and stop times when resuming during remux after rename after source removal or after upload")
        void recordingTimeOnResume() throws Exception {
            for (String checkpoint : List.of("part", "rename", "removed", "uploaded")) {
                Instant started = now;
                start();
                clip(60, "1700000000-123456.mp4");
                Path chosen = clip(120, "1700000090-789123.mp4");
                now = now.plusSeconds(210);
                finish(210);
                recordings.ended(broadcast);
                Instant stopped = now;
                now = now.plusSeconds(10);
                Claim previous = worker.claim(now).orElseThrow();
                if (checkpoint.equals("part") || checkpoint.equals("rename")) {
                    Files.copy(chosen, Files.createDirectories(folder().resolve("out")).resolve(
                            checkpoint.equals("part") ? previous.token() + ".part" : "final.mp4"));
                } else {
                    doAnswer(call -> {
                        assertThat(chosen).doesNotExist();
                        if (checkpoint.equals("uploaded")) call.callRealMethod();
                        throw new IllegalStateException("interrupted");
                    }).doCallRealMethod().when(store).put(any(), any());
                    assertThatThrownBy(() -> processor.process(previous))
                            .isInstanceOf(IllegalStateException.class).hasMessage("interrupted");
                }
                now = now.plusSeconds(300);
                worker.runOnce();
                assertThat(field("status")).as(checkpoint).isEqualTo("READY");
                assertThat(db.queryForObject("SELECT recorded_from FROM video WHERE id=?", Timestamp.class, id())
                        .toInstant()).isEqualTo(Instant.ofEpochMilli(1700000090789L));
                assertThat(db.queryForObject("SELECT recording_started_at FROM video WHERE id=?", Timestamp.class, id())
                        .toInstant()).isEqualTo(started);
                assertThat(db.queryForObject("SELECT recording_stopped_at FROM video WHERE id=?", Timestamp.class, id())
                        .toInstant()).isEqualTo(stopped);
            }
        }

        @Test
        @DisplayName("should grant exactly one claim and increment attempts once when both workers select the same due row before either update (AC 2)")
        void sameCandidate() throws Exception {
            prepare(60);
            long expected = id();
            var selected = new CyclicBarrier(2);
            var paused = mock(VideoMapper.class, org.mockito.AdditionalAnswers.delegatesTo(mapper));
            doAnswer(call -> {
                var candidate = mapper.next(now);
                assertThat(candidate).contains(expected);
                selected.await(10, TimeUnit.SECONDS);
                return candidate;
            }).when(paused).next(now);
            var contender = new VideoWorker(paused, processor, clock, cleanup, uploads);
            try (var pool = Executors.newFixedThreadPool(2)) {
                var first = pool.submit(() -> contender.claim(now));
                var second = pool.submit(() -> contender.claim(now));
                var claims = List.of(first.get(15, TimeUnit.SECONDS), second.get(15, TimeUnit.SECONDS));
                assertThat(claims.stream().flatMap(java.util.Optional::stream).map(Claim::token))
                        .containsExactly(field("claim_token"));
                assertThat(field("attempts")).isEqualTo("1");
            }
        }

        @Test
        @DisplayName("should reject a claim one second before and allow it exactly at each retry deadline of 1, 2, 4 and 8 minutes (AC 8)")
        void retryDeadlines() throws Exception {
            prepare(60);
            doThrow(new IllegalStateException("offline")).when(store).put(any(), any());
            int attempts = 0;
            for (int minutes : List.of(1, 2, 4, 8)) {
                worker.runOnce();
                now = now.plusSeconds(60L * minutes);
                assertThat(worker.claim(now.minusSeconds(1))).isEmpty();
                assertThat(field("attempts")).isEqualTo(Integer.toString(++attempts));
                assertThat(db.queryForObject("SELECT next_attempt_at FROM video WHERE id=?", Timestamp.class, id())
                        .toInstant()).isEqualTo(now);
            }
            assertThat(worker.claim(now)).isPresent();
            assertThat(field("attempts")).isEqualTo("5");
        }

        @Test
        @DisplayName("should retry after 1 2 4 and 8 minutes and publish once when storage recovers before the fifth attempt")
        void retry() throws Exception {
            prepare(60);
            doThrow(new IllegalStateException("offline")).doThrow(new IllegalStateException("offline"))
                    .doThrow(new IllegalStateException("offline")).doThrow(new IllegalStateException("offline"))
                    .doCallRealMethod().when(store).put(any(), any());
            for (int minutes : List.of(1, 2, 4, 8)) {
                worker.runOnce();
                now = now.plusSeconds(60L * minutes);
                assertThat(db.queryForObject("SELECT next_attempt_at FROM video WHERE id=?", Timestamp.class, id())
                        .toInstant()).isEqualTo(now);
                assertThat(field("status")).isEqualTo("PROCESSING");
            }
            worker.runOnce();
            assertThat(field("status")).isEqualTo("READY");
            assertThat(field("COUNT(*)")).isEqualTo("1");
        }

        private void race(Runnable task) throws Exception {
            var rendezvous = new CyclicBarrier(2);
            try (var pool = Executors.newFixedThreadPool(2)) {
                var futures = List.of(1,2).stream().map(index -> pool.submit(() -> {
                    rendezvous.await(5, TimeUnit.SECONDS);
                    task.run();
                    return null;
                })).toList();
                for (var future : futures) future.get(60, TimeUnit.SECONDS);
            }
        }

        @Test
        @DisplayName("should leave one video row and one object when two end signals race with both workers")
        void concurrent() throws Exception {
            start();
            clip(60, "1700000000-000000.mp4");
            finish(60);
            race(() -> recordings.ended(broadcast));
            now = now.plusSeconds(10);
            race(worker::runOnce);
            assertThat(field("COUNT(*)")).isEqualTo("1");
            assertThat(field("status")).isEqualTo("READY");
            String key = field("object_name");
            verify(store, times(1)).put(eq(key), any());
            assertThat(store.size(key)).isPositive();
            assertThatThrownBy(() -> db.update("""
                    INSERT INTO video(channel_id,broadcast_id,kind,status,title,object_name)
                    VALUES (?,?,'REPLAY','RECORDING','중복','videos/repeated.mp4')""", channel, broadcast))
                    .isInstanceOf(DuplicateKeyException.class).hasMessageContaining("UK_VIDEO_BROADCAST");
        }

        @Test
        @DisplayName("should reject a second claim at 299 seconds and resume at 300 with one object when the worker dies during remux or after upload")
        void takeover() throws Exception {
            for (boolean uploaded : List.of(false, true)) {
                prepare(60);
                Claim first = worker.claim(now).orElseThrow();
                String key = field("object_name");
                if (uploaded) {
                    Path output = Files.createDirectories(folder().resolve("out")).resolve("final.mp4");
                    Files.copy(folder().resolve("live/" + channel + "/1700000000-123456.mp4"), output);
                    store.put(key, output);
                }
                assertThat(first.expiresAt()).isEqualTo(now.plusSeconds(300));
                assertThat(worker.claim(now.plusSeconds(299))).isEmpty();
                now = now.plusSeconds(300);
                worker.runOnce();
                assertThat(field("status")).isEqualTo("READY");
                assertThat(field("object_name")).isEqualTo(key);
                assertThat(store.size(key)).isPositive();
                assertThat(field("COUNT(*)")).isEqualTo("1");
            }
        }

        @Test
        @DisplayName("should discard stale results and retain the new final file when the expired worker returns after takeover")
        void late() throws Exception {
            prepare(60);
            Claim old = worker.claim(now).orElseThrow();
            now = now.plusSeconds(300);
            Claim newer = worker.claim(now).orElseThrow();
            Path output = Files.createDirectories(folder().resolve("out")).resolve("final.mp4");
            Files.writeString(output, "new owner");
            processor.process(old);
            assertThat(Files.readString(output)).isEqualTo("new owner");
            assertThat(field("claim_token")).isEqualTo(newer.token());
            assertThat(field("status")).isEqualTo("PROCESSING");
            verify(store, never()).put(any(), any());
        }

        @Test
        @DisplayName("should keep the claim past five minutes when a running worker renews every minute")
        void heartbeat() throws Exception {
            prepare(60);
            Claim active = worker.claim(now).orElseThrow();
            for (int i = 0; i < 6; i++) {
                now = now.plusSeconds(60);
                worker.renew(active);
                assertThat(worker.claim(now)).isEmpty();
            }
            assertThat(field("claim_token")).isEqualTo(active.token());
            assertThat(worker.claim(now.plusSeconds(300))).isPresent();
        }

        @Test
        @DisplayName("should allow recovery after four crashes and stop at FAILED after five when every attempt dies")
        void crashLimit() throws Exception {
            prepare(60);
            for (int i = 0; i < 5; i++) {
                assertThat(worker.claim(now)).isPresent();
                now = now.plusSeconds(300);
            }
            worker.runOnce();
            assertThat(field("status")).isEqualTo("FAILED");
            assertThat(field("attempts")).isEqualTo("5");
        }

        @Test
        @DisplayName("should hide the FAILED video with STORE_FAILED when the fifth upload fails")
        void exhausted() throws Exception {
            prepare(60);
            doThrow(new IllegalStateException("offline")).when(store).put(any(), any());
            for (int i = 0; i < 5; i++) {
                worker.runOnce();
                now = now.plusSeconds(480);
            }
            assertThat(field("status")).isEqualTo("FAILED");
            assertThat(field("failure_reason")).isEqualTo("STORE_FAILED");
            mvc.perform(get("/api/channels/" + channel + "/videos")).andExpect(status().isOk())
                    .andExpect(jsonPath("$.items").isEmpty());
        }
    }

    @Nested
    class Remux {
        private interface Remuxing {
            Process start(Path part, Process failed) throws Exception;
        }

        private final ProcessBuilder real = new ProcessBuilder().redirectError(ProcessBuilder.Redirect.DISCARD);

        private Path part(Claim claim) {
            return folder().resolve("out").resolve(claim.token() + ".part");
        }

        private List<Path> parts() throws Exception {
            try (var files = Files.list(folder().resolve("out"))) {
                return files.filter(file -> file.toString().endsWith(".part")).toList();
            }
        }

        // 다시 담는 ffmpeg 실행만 가로챈다. null을 돌려주면 실제로 실행한다
        private MockedConstruction<ProcessBuilder> intercept(Remuxing remuxing) throws Exception {
            Process failed = mock(Process.class);
            when(failed.waitFor(anyLong(), any())).thenReturn(true);
            when(failed.exitValue()).thenReturn(1);
            when(failed.getInputStream()).thenReturn(InputStream.nullInputStream());
            return mockConstruction(ProcessBuilder.class, (builder, context) -> {
                var args = (String[]) context.arguments().getFirst();
                Path output = Path.of(args[args.length - 1]);
                when(builder.redirectError(ProcessBuilder.Redirect.DISCARD)).thenReturn(builder);
                when(builder.start()).thenAnswer(call -> {
                    Process replaced = args[0].equals("ffmpeg") && output.toString().endsWith(".part")
                            ? remuxing.start(output, failed) : null;
                    return replaced == null ? real.command(args).start() : replaced;
                });
            });
        }

        @Test
        @DisplayName("should leave no partial file after each of five attempts when ffmpeg fails after writing part of the result")
        void failedAttempts() throws Exception {
            prepare(60);
            var written = new ArrayList<Path>();
            try (var commands = intercept((part, failed) -> {
                written.add(Files.writeString(part, "partial"));
                return failed;
            })) {
                for (int i = 1; i <= 5; i++) {
                    worker.runOnce();
                    assertThat(written).hasSize(i);
                    assertThat(parts()).isEmpty();
                    now = now.plusSeconds(480);
                }
            }
            assertThat(field("status")).isEqualTo("FAILED");
            assertThat(folder().resolve("live/" + channel + "/1700000000-123456.mp4")).isNotEmptyFile();
        }

        @Test
        @DisplayName("should report the ffmpeg failure when the partial file cannot be deleted")
        void failureCause() throws Exception {
            prepare(60);
            Claim claim = worker.claim(now).orElseThrow();
            try (var commands = intercept((part, failed) -> {
                // 비어 있지 않은 폴더는 지우기가 실패한다
                Files.createFile(Files.createDirectories(part).resolve("blocked"));
                return failed;
            })) {
                assertThatThrownBy(() -> processor.process(claim)).isInstanceOf(UncheckedIOException.class)
                        .hasRootCauseMessage("미디어 처리 실패");
            }
            assertThat(part(claim)).isDirectory();
        }

        @Test
        @DisplayName("should delete the partial file of a dead worker before remuxing when another worker takes over")
        void deadWorker() throws Exception {
            prepare(60);
            Claim dead = worker.claim(now).orElseThrow();
            Files.createDirectories(folder().resolve("out"));
            Files.writeString(part(dead), "partial");
            now = now.plusSeconds(300);
            var found = new ArrayList<List<Path>>();
            try (var commands = intercept((part, failed) -> {
                found.add(parts());
                return null;
            })) {
                worker.runOnce();
            }
            assertThat(found).containsExactly(List.of());
            assertThat(field("status")).isEqualTo("READY");
        }

        // 다른 연결에서 기다리지 않고 잠가 본다. 선점 UPDATE도 같은 행 잠금이 필요하다
        private boolean lockedForOthers() throws Exception {
            try (var pool = Executors.newSingleThreadExecutor()) {
                return pool.submit(() -> {
                    try {
                        db.queryForObject("SELECT id FROM video WHERE broadcast_id=? FOR UPDATE NOWAIT", Long.class, broadcast);
                        return false;
                    } catch (DataAccessException busy) {
                        assertThat(busy.getCause()).isInstanceOfSatisfying(SQLException.class,
                                cause -> assertThat(cause.getErrorCode()).isEqualTo(54));
                        return true;
                    }
                }).get(10, TimeUnit.SECONDS);
            }
        }

        @Test
        @DisplayName("should hold the video row so that no other worker can claim it until the partial files of a dead worker are deleted")
        void deletesUnderLock() throws Exception {
            prepare(60);
            Claim dead = worker.claim(now).orElseThrow();
            Files.createDirectories(folder().resolve("out"));
            Files.writeString(part(dead), "partial");
            now = now.plusSeconds(300);
            Claim claim = worker.claim(now).orElseThrow();
            var steps = new ArrayList<String>();
            var observed = new TransactionTemplate(tx.getTransactionManager()) {
                @Override
                public <T> T execute(TransactionCallback<T> action) {
                    return super.execute(status -> {
                        boolean before = Files.exists(part(dead));
                        T result = action.doInTransaction(status);
                        try {
                            steps.add("before=" + before + " after=" + Files.exists(part(dead))
                                    + " locked=" + lockedForOthers());
                        } catch (Exception failure) {
                            throw new IllegalStateException(failure);
                        }
                        return result;
                    });
                }
            };
            new ReplayProcessor(mapper, store, settings, observed, clock, quota, archive).process(claim);
            assertThat(steps).first().isEqualTo("before=true after=false locked=true");
            assertThat(field("status")).isEqualTo("READY");
        }

        @Test
        @DisplayName("should stop before remuxing and keep the new worker's partial file when the claim is lost while reading the recording length")
        void lostBeforeRemux() throws Exception {
            prepare(60);
            Claim old = worker.claim(now).orElseThrow();
            now = now.plusSeconds(300);
            Files.createDirectories(folder().resolve("out"));
            var newer = new ArrayList<Claim>();
            try (var commands = mockConstruction(ProcessBuilder.class, (builder, context) -> {
                var args = (String[]) context.arguments().getFirst();
                when(builder.redirectError(ProcessBuilder.Redirect.DISCARD)).thenReturn(builder);
                when(builder.start()).thenAnswer(call -> {
                    if (newer.isEmpty()) {
                        newer.add(worker.claim(now).orElseThrow());
                        Files.writeString(part(newer.getFirst()), "new owner");
                    }
                    return real.command(args).start();
                });
            })) {
                processor.process(old);
                assertThat(commands.constructed()).hasSize(1);
            }
            assertThat(parts()).containsExactly(part(newer.getFirst()));
            assertThat(part(newer.getFirst())).hasContent("new owner");
        }

        @Test
        @DisplayName("should delete only its own partial file and keep the new worker's files when the claim is lost during remuxing")
        void lostDuringRemux() throws Exception {
            prepare(60);
            Claim old = worker.claim(now).orElseThrow();
            now = now.plusSeconds(300);
            Path output = folder().resolve("out/final.mp4");
            var newer = new ArrayList<Claim>();
            try (var commands = intercept((part, failed) -> {
                newer.add(worker.claim(now).orElseThrow());
                Files.writeString(part(newer.getFirst()), "new owner");
                Files.writeString(output, "new final");
                return null;
            })) {
                processor.process(old);
            }
            assertThat(parts()).containsExactly(part(newer.getFirst()));
            assertThat(part(newer.getFirst())).hasContent("new owner");
            assertThat(output).hasContent("new final");
            assertThat(field("claim_token")).isEqualTo(newer.getFirst().token());
        }
    }

    @Nested
    class ProcessReplay {
        @Test
        @DisplayName("should preserve both sources and the video for retry when a probe stub exits with code 137 only for the valid 120 second segment alongside a valid 20 second segment")
        void killedProbe() throws Exception {
            start();
            Path shortClip = clip(20, "1699999900-000000.mp4");
            Path longClip = clip(120, "1700000000-123456.mp4");
            finish(140);
            recordings.ended(broadcast);
            now = now.plusSeconds(10);
            Process killed = mock(Process.class);
            when(killed.waitFor(anyLong(), any())).thenReturn(true);
            when(killed.exitValue()).thenReturn(137);
            var real = new ProcessBuilder().redirectError(ProcessBuilder.Redirect.DISCARD);
            try (var commands = mockConstruction(ProcessBuilder.class, (builder, context) -> {
                var args = (String[]) context.arguments().getFirst();
                when(builder.redirectError(ProcessBuilder.Redirect.DISCARD)).thenReturn(builder);
                when(builder.start()).thenAnswer(call ->
                        args[0].equals("ffprobe") && args[args.length - 1].equals(longClip.toString())
                                ? killed : real.command(args).start());
            })) {
                worker.runOnce();
                verify(killed).exitValue();
            }
            assertThat(shortClip).exists();
            assertThat(longClip).exists();
            assertThat(field("status")).isEqualTo("PROCESSING");
            now = now.plusSeconds(60);
            worker.runOnce();
            assertThat(field("status")).isEqualTo("READY");
            assertThat(field("duration_seconds")).isEqualTo("120");
        }

        @Test
        @DisplayName("should publish the longest valid segment as partial with its own start time when a MediaMTX restart leaves an empty mp4 beside a two minute recording")
        void emptySegment() throws Exception {
            prepare(120);
            Files.createFile(folder().resolve("live/" + channel + "/1699999900-000000.mp4"));
            worker.runOnce();
            assertThat(field("status")).isEqualTo("READY");
            assertThat(field("duration_seconds")).isEqualTo("120");
            assertThat(field("partial")).isEqualTo("1");
            assertThat(db.queryForObject("SELECT recorded_from FROM video WHERE id=?", Timestamp.class, id())
                    .toInstant()).isEqualTo(Instant.ofEpochMilli(1700000000123L));
            assertThat(store.size(field("object_name"))).isPositive();
        }

        @Test
        @Tag("slow-replay-limit")
        @DisplayName("should publish a partial playable object of at most 1500000000 bytes when a valid recording below 1800 seconds exceeds the byte limit between rounds (AC 5)")
        void byteLimit() throws Exception {
            start();
            Path source = Files.createDirectories(folder().resolve("live/" + channel)).resolve("1700000000-123456.mp4");
            // 단색 영상에 H.264 고정 비트레이트 채움 데이터를 넣어 재생 시간이 아닌 바이트 한도에서 자른다.
            Process encoding = new ProcessBuilder("ffmpeg", "-loglevel", "error", "-f", "lavfi", "-i",
                    "color=size=64x64:rate=25", "-t", "155", "-c:v", "libx264", "-b:v", "80M",
                    "-maxrate", "80M", "-bufsize", "80M", "-x264-params", "nal-hrd=cbr",
                    "-movflags", "frag_keyframe+empty_moov", source.toString()).inheritIO().start();
            assertThat(encoding.waitFor(90, TimeUnit.SECONDS)).isTrue();
            assertThat(encoding.exitValue()).isZero();
            assertThat(Files.size(source)).isGreaterThan(1500000000L);
            finish(155);
            recordings.ended(broadcast);
            now = now.plusSeconds(10);
            worker.runOnce();
            assertThat(field("status")).isEqualTo("READY");
            assertThat(field("partial")).isEqualTo("1");
            assertThat(Integer.parseInt(field("duration_seconds"))).isBetween(60, 154);
            String key = field("object_name");
            assertThat(store.size(key)).isBetween(1L, 1500000000L);
            Process decode = new ProcessBuilder("ffmpeg", "-loglevel", "error", "-nostdin", "-xerror",
                    "-ss", "100", "-i", store.signGet(key).url(), "-frames:v", "1", "-f", "null", "-")
                    .redirectError(ProcessBuilder.Redirect.DISCARD).start();
            assertThat(decode.waitFor(30, TimeUnit.SECONDS)).isTrue();
            assertThat(decode.exitValue()).isZero();
        }

        @Test
        @DisplayName("should preserve the longest segment start time before source cleanup and mark partial when several recordings exist")
        void longest() throws Exception {
            prepare(60);
            clip(80, "1700000090-789123.mp4");
            doAnswer(call -> {
                assertThat(db.queryForObject("SELECT recorded_from FROM video WHERE id=?", Timestamp.class, id())
                        .toInstant()).isEqualTo(Instant.ofEpochMilli(1700000090789L));
                return call.callRealMethod();
            }).when(store).put(any(), any());
            worker.runOnce();
            assertThat(field("duration_seconds")).isEqualTo("80");
            assertThat(field("partial")).isEqualTo("1");
            assertThat(folder()).doesNotExist();
        }

        @Test
        @DisplayName("should cap playback at 1800 seconds and 1500000000 bytes and show 방송의 일부만 저장되었습니다 when either limit is crossed between rounds")
        void cap() throws Exception {
            prepare(1801);
            worker.runOnce();
            assertThat(field("duration_seconds")).isEqualTo("1800");
            assertThat(store.size(field("object_name"))).isBetween(1L, 1500000000L);
            mvc.perform(get("/api/videos/" + id())).andExpect(status().isOk())
                    .andExpect(jsonPath("$.video.partial").value(true));
        }

        @Test
        @DisplayName("should remove the row and folder at 59 seconds and publish at 60 when remux duration straddles one minute")
        void minLength() throws Exception {
            prepare(59);
            long shortId = Long.parseLong(field("id"));
            db.update("INSERT INTO chat_message VALUES(?,1,1,?,'시청자','글',0)", shortId, owner);
            worker.runOnce();
            assertThat(db.queryForObject("SELECT COUNT(*) FROM chat_message WHERE video_id=?", Integer.class, shortId)).isZero();
            assertThat(field("COUNT(*)")).isEqualTo("0");
            assertThat(folder()).doesNotExist();
            prepare(60);
            long fullId = Long.parseLong(field("id"));
            db.update("INSERT INTO chat_message VALUES(?,1,1,?,'시청자','글',0)", fullId, owner);
            worker.runOnce();
            assertThat(field("status")).isEqualTo("READY");
            assertThat(field("duration_seconds")).isEqualTo("60");
            assertThat(db.queryForObject("SELECT COUNT(*) FROM chat_message WHERE video_id=?", Integer.class, fullId)).isEqualTo(1);
        }

        @Test
        @DisplayName("should wait at nine seconds and start at ten when a broadcast has just ended")
        void gracePeriod() throws Exception {
            prepare(60);
            assertThat(worker.claim(now.minusSeconds(1))).isEmpty();
            assertThat(worker.claim(now)).isPresent();
        }

        @Test
        @DisplayName("should keep the full label at a twenty second gap and mark partial at twenty one when recording began late")
        void missingStart() throws Exception {
            for (int gap : List.of(20,21)) {
                start();
                clip(60, "1700000000-123456.mp4");
                finish(60 + gap);
                recordings.ended(broadcast);
                now = now.plusSeconds(10);
                worker.runOnce();
                assertThat(field("partial")).isEqualTo(gap == 20 ? "0" : "1");
            }
        }

        @Test
        @DisplayName("should fail with NO_RECORDING without retry when no source exists")
        void noRecording() {
            start();
            finish(60);
            recordings.ended(broadcast);
            now = now.plusSeconds(10);
            worker.runOnce();
            assertThat(field("status")).isEqualTo("FAILED");
            assertThat(field("failure_reason")).isEqualTo("NO_RECORDING");
            assertThat(worker.claim(now.plusSeconds(3600))).isEmpty();
        }

        @Test
        @DisplayName("should publish with a placeholder when thumbnail extraction fails")
        void placeholder() throws Exception {
            prepare(60);
            Path images = root.resolve("images");
            FileSystemUtils.deleteRecursively(images);
            Files.createFile(images);
            try {
                worker.runOnce();
                assertThat(field("status")).isEqualTo("READY");
                assertThat(field("image_name")).isNull();
            } finally {
                Files.delete(images);
            }
        }

        @Test
        @DisplayName("should withhold READY and preserve retry input when stored length differs from the final file")
        void damaged() throws Exception {
            prepare(60);
            doReturn(1L).when(store).size(any());
            worker.runOnce();
            assertThat(field("status")).isEqualTo("PROCESSING");
            assertThat(folder().resolve("out/final.mp4")).isRegularFile();
            assertThat(field("attempts")).isEqualTo("1");
        }
    }

    @Nested
    class Detail {
        @Test
        @DisplayName("should allow only the owner to play a private READY replay when the broadcast used REVIEW")
        void privateVideo() throws Exception {
            assertThat(store.configured()).isTrue();
            db.update("UPDATE channel SET replay_setting='REVIEW' WHERE id=?", channel);
            prepare(60);
            worker.runOnce();
            mvc.perform(get("/api/videos/" + id()).with(authentication(
                    UsernamePasswordAuthenticationToken.authenticated(new LoginMember(owner, Role.STREAMER), null, List.of()))))
                    .andExpect(status().isOk()).andExpect(jsonPath("$.playbackUrl").isString());
            mvc.perform(get("/api/videos/" + id()).with(authentication(
                    UsernamePasswordAuthenticationToken.authenticated(new LoginMember(signUp(), Role.MEMBER), null, List.of()))))
                    .andExpect(status().isNotFound()).andExpect(jsonPath("$.code").value("VIDEO_NOT_FOUND"));
        }

        @Test
        @DisplayName("should return 404 VIDEO_NOT_FOUND and show 볼 수 없는 동영상입니다 when the video is missing private processing recording or failed for a visitor")
        void hidden() throws Exception {
            start();
            for (String state : List.of("RECORDING","PROCESSING","FAILED","READY")) {
                db.update("UPDATE video SET status=?,is_public=0 WHERE id=?", state, id());
                mvc.perform(get("/api/videos/" + id())).andExpect(status().isNotFound())
                        .andExpect(jsonPath("$.code").value("VIDEO_NOT_FOUND"));
            }
            mvc.perform(get("/api/videos/999999999")).andExpect(status().isNotFound())
                    .andExpect(jsonPath("$.code").value("VIDEO_NOT_FOUND"));
        }
    }

    @Nested
    class Channel {
        @Test
        @DisplayName("should reject negative offset with 400 and return the first public page at zero when offset is supplied")
        void offset() throws Exception {
            prepare(60);
            worker.runOnce();
            mvc.perform(get("/api/channels/" + channel + "/videos?offset=-1"))
                    .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("INVALID_INPUT"));
            mvc.perform(get("/api/channels/" + channel + "/videos?offset=0")).andExpect(status().isOk())
                    .andExpect(jsonPath("$.items[0].id").value(id()))
                    .andExpect(jsonPath("$.items[0].title").value("첫방송"))
                    .andExpect(jsonPath("$.items[0].durationSeconds").value(60))
                    .andExpect(jsonPath("$.items[0].imageName").isString())
                    .andExpect(jsonPath("$.hasMore").value(false));
        }
    }

    @Nested
    class Storage {
        @Test
        @DisplayName("should return partial MP4 bytes from the browser host when a signed one hour link is used for a range request")
        void range() throws Exception {
            var file = Files.writeString(root.resolve("range.mp4"), "abcdef");
            String key = "videos/range.mp4";
            store.put(key, file);
            Instant start = Instant.now();
            SignedUrl signed = store.signGet(key);
            assertThat(signed.expiresAt()).isBetween(start.plusSeconds(3599), Instant.now().plusSeconds(3601));
            assertThat(signed.url()).startsWith(storageUrl().replace("localhost", "127.0.0.1"))
                    .contains("X-Amz-Expires=3600");
            try (var client = HttpClient.newHttpClient()) {
                var response = client.send(HttpRequest.newBuilder(URI.create(signed.url()))
                        .header("Range","bytes=1-2").build(), HttpResponse.BodyHandlers.ofString());
                assertThat(response.statusCode()).isEqualTo(206);
                assertThat(response.body()).isEqualTo("bc");
                assertThat(response.headers().firstValue("Content-Type")).contains("video/mp4");
            }
        }

        @Test
        @DisplayName("should omit signed URLs from both app and nginx logs when playback and storage requests succeed or fail")
        @ExtendWith(OutputCaptureExtension.class)
        void redaction(CapturedOutput logs) throws Exception {
            prepare(60);
            worker.runOnce();
            var detail = mvc.perform(get("/api/videos/" + id())).andExpect(status().isOk())
                    .andReturn().getResponse().getContentAsString();
            assertThat(detail).contains("X-Amz-Signature");
            assertThatThrownBy(() -> store.size("videos/missing.mp4")).isInstanceOf(IllegalStateException.class)
                    .hasMessageNotContaining("http");
            assertThat(logs.getAll()).doesNotContain("X-Amz-Signature", "check193-pass");
            String nginx = Files.readString(Path.of("../infra/nginx/nginx.conf"));
            assertThat(nginx).doesNotContain("$sent_http_location", "$upstream_http_location",
                    "$response_body", "$http_referer", "$upstream_response_body");
        }
    }
}
