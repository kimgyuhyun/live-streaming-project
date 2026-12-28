package com.livestream.video;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.AdditionalAnswers.delegatesTo;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.livestream.TestcontainersConfiguration;
import com.livestream.UniqueSuffix;
import com.livestream.chat.ChatService;
import com.livestream.member.LoginMember;
import com.livestream.member.MemberService;
import com.livestream.member.Role;
import com.livestream.member.SignUpRequest;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.*;
import java.util.stream.IntStream;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.data.redis.connection.stream.StreamRecords;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.session.Session;
import org.springframework.session.SessionRepository;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

@SpringBootTest
@AutoConfigureMockMvc
@Import(TestcontainersConfiguration.class)
class ReplayChatTest {
    @Autowired JdbcTemplate db;
    @Autowired MockMvc mvc;
    @Autowired MemberService members;
    @Autowired StringRedisTemplate redis;
    @Autowired SessionRepository<? extends Session> sessions;
    @Autowired ReplayChatService service;
    @Autowired ChatService chat;
    @Autowired ChatReplayMapper mapper;
    private ChatLogRound round;
    @Autowired StudioVideoService studio;
    @Autowired VideoWorker worker;
    @Autowired VideoCleanup cleanup;
    @MockitoBean VideoStore store;
    @MockitoBean com.livestream.channel.StudioTermsService terms;
    @Autowired ChatArchive saved;
    private ChatArchive archive;
    private final Instant start = Instant.now().minusSeconds(600).truncatedTo(java.time.temporal.ChronoUnit.SECONDS);
    private final long base = start.toEpochMilli();
    private long owner, viewer, channel, video, broadcast;
    private String stream, live, entry;
    private final List<String> streams = new ArrayList<>();

    @BeforeEach
    void setup() {
        archive = mock(ChatArchive.class, delegatesTo(saved));
        round = new ChatLogRound(redis, mapper, archive);
        when(terms.hasAgreed(anyLong())).thenReturn(true);
        owner = member();
        viewer = member();
        db.update("UPDATE member SET role='STREAMER' WHERE id=?", owner);
        channel = channel(owner);
        video = replay(channel);
        broadcast = db.queryForObject("SELECT broadcast_id FROM video WHERE id=?", Long.class, video);
        entry = channel + ":" + broadcast;
        stream = "chat:log:" + broadcast;
        streams.add(stream);
        live = "chat:live:" + channel;
        redis.opsForSet().add("chat:logs", entry);
        redis.opsForValue().set(live, Long.toString(broadcast));
    }

    @AfterEach
    void clean() {
        redis.delete(live);
        redis.delete(streams);
        redis.opsForSet().remove("chat:logs", entry);
        redis.delete("chat:log:stats:" + broadcast);
        db.update("DELETE FROM chat_restriction WHERE member_id=?", viewer);
        db.update("DELETE FROM donation WHERE donor_member_id=?", viewer);
        if (db.queryForObject("SELECT COUNT(*) FROM user_tables WHERE table_name='CHAT_MESSAGE'", Integer.class) > 0) {
            db.update("DELETE FROM chat_hidden WHERE member_id=?", viewer);
            db.update("DELETE FROM chat_message WHERE member_id=?", viewer);
        }
        db.update("DELETE FROM video WHERE channel_id IN (SELECT id FROM channel WHERE member_id IN (?,?))", owner, viewer);
        db.update("DELETE FROM broadcast WHERE channel_id IN (SELECT id FROM channel WHERE member_id IN (?,?))", owner, viewer);
        db.update("DELETE FROM channel WHERE member_id IN (?,?)", owner, viewer);
    }

    private long member() {
        return members.signUp(new SignUpRequest("v" + UniqueSuffix.next() + "@example.com",
                "abcd1234", "영상" + UniqueSuffix.next())).id();
    }

    private long channel(long member) {
        db.update("INSERT INTO channel(member_id,name,title) VALUES(?,?,'채널')", member, "영상" + UniqueSuffix.next());
        return db.queryForObject("SELECT id FROM channel WHERE member_id=?", Long.class, member);
    }

    private long replay(long channelId) {
        db.update("INSERT INTO broadcast(channel_id,started_at,ended_at) VALUES(?,?,?)",
                channelId, Timestamp.from(start), Timestamp.from(start.plusSeconds(120)));
        long id = db.queryForObject("SELECT MAX(id) FROM broadcast WHERE channel_id=?", Long.class, channelId);
        db.update("""
                INSERT INTO video(channel_id,broadcast_id,kind,status,title,object_name,duration_seconds,is_public,
                    recording_started_at,recorded_from,processing_base_at)
                VALUES(?,?,'REPLAY','READY','영상',?,120,1,?,?,?)
                """, channelId, id, UUID.randomUUID().toString(), Timestamp.from(start), start.atOffset(java.time.ZoneOffset.UTC),
                Timestamp.from(start.plusSeconds(120)));
        return db.queryForObject("SELECT id FROM video WHERE broadcast_id=?", Long.class, id);
    }

    private void donate(long offset) {
        db.update("""
                INSERT INTO donation(transfer_id,donor_member_id,channel_id,broadcast_id,amount,message,donor_nickname,created_at)
                VALUES(?,?,?,?,500,'응원','후원자',SYS_EXTRACT_UTC(?))
                """, -broadcast, viewer, channel, broadcast, start.plusMillis(offset).atOffset(java.time.ZoneOffset.UTC));
    }

    private StoredChat message(long offset, long seq) {
        return new StoredChat(base + offset, seq, viewer, "그때", "글" + seq, true);
    }

    private void add(long offset, long seq) {
        var fields = Map.of("type", "CHAT", "memberId", Long.toString(viewer), "nickname", "그때",
                "text", "글" + seq, "badge", "STREAMER");
        redis.opsForStream().add(StreamRecords.mapBacked(fields).withStreamKey(stream)
                .withId(org.springframework.data.redis.connection.stream.RecordId.of((base + offset) + "-" + seq)));
    }

    private void seed(int count) {
        redis.execute(org.springframework.data.redis.core.script.RedisScript.of("""
                for i = 1, tonumber(ARGV[1]) do
                    redis.call('XADD',KEYS[1],ARGV[2] .. '-' .. i,'type','CHAT','memberId',ARGV[3],
                        'nickname','그때','text','글' .. i,'badge','STREAMER')
                end
                return 1
                """, Long.class), List.of(stream), String.valueOf(count), String.valueOf(base + 5000), String.valueOf(viewer));
    }

    private int count() {
        return db.queryForObject("SELECT COUNT(*) FROM chat_message WHERE video_id=?", Integer.class, video);
    }

    private void verifySaved(int expected) {
        assertThat(count()).isEqualTo(expected);
        assertThat(db.queryForList("SELECT seq FROM chat_message WHERE video_id=? ORDER BY seq", Long.class, video))
                .containsExactlyElementsOf(java.util.stream.LongStream.rangeClosed(1, expected).boxed().toList());
        assertThat(redis.opsForStream().size(stream)).isEqualTo(100L);
        assertThat(redis.opsForStream().range(stream, org.springframework.data.domain.Range.unbounded()).getFirst()
                .getValue().get("text")).isEqualTo("글" + (expected - 99));
    }

    private String login() {
        return login(sessions);
    }

    private <T extends Session> String login(SessionRepository<T> repository) {
        T session = repository.createSession();
        repository.save(session);
        return session.getId();
    }

    private org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder asOwner(
            org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder request) {
        return request.with(authentication(UsernamePasswordAuthenticationToken.authenticated(
                new LoginMember(owner, Role.STREAMER), null, List.of(new org.springframework.security.core.authority.SimpleGrantedAuthority("ROLE_STREAMER")))));
    }

    @Nested
    class Chat {
        @Test
        @DisplayName("should combine chats and donations in sent order with chat first at ties and original names when a guest opens a replay")
        void mixed() throws Exception {
            donate(5000);
            archive.save(video, List.of(message(5000, 2), message(5000, 1), message(6000, 3)));
            mvc.perform(get("/api/videos/" + video + "/chat"))
                    .andExpect(status().isOk()).andExpect(jsonPath("$.items.length()").value(4))
                    .andExpect(jsonPath("$.items[0].id").value("c" + (base + 5000) + "-1"))
                    .andExpect(jsonPath("$.items[0].nickname").value("그때"))
                    .andExpect(jsonPath("$.items[0].badge").value("STREAMER"))
                    .andExpect(jsonPath("$.items[0].atMs").value(2000))
                    .andExpect(jsonPath("$.items[1].text").value("글2"))
                    .andExpect(jsonPath("$.items[2].type").value("DONATION"))
                    .andExpect(jsonPath("$.items[2].amount").value(500))
                    .andExpect(jsonPath("$.items[2].atMs").value(2000))
                    .andExpect(jsonPath("$.items[3].atMs").value(3000))
                    .andExpect(jsonPath("$.items[*].memberId").doesNotExist())
                    .andExpect(jsonPath("$.hasAny").value(true));
        }

        @Test
        @DisplayName("should clamp early messages to zero and exclude both outside edges when playback starts and ends")
        void edges() {
            archive.save(video, List.of(message(-1, 1), message(0, 2), message(2999, 3), message(3000, 4),
                    message(122999, 5), message(123000, 6)));
            donate(123000);
            var page = service.chat(video, null, 0, false);
            assertThat(page.items()).extracting(ReplayChatItem::text).containsExactly("글2", "글3", "글4");
            assertThat(page.items()).extracting(ReplayChatItem::atMs).containsExactly(0L, 0L, 0L);
            var last = service.chat(video, null, 60000, false);
            assertThat(last.items()).extracting(ReplayChatItem::atMs).containsExactly(119999L);
            assertThat(last.untilMs()).isEqualTo(120000);
            assertThat(service.chat(video, null, 120001, false).items()).isEmpty();
            db.update("DELETE FROM chat_message WHERE video_id=?", video);
            assertThat(service.chat(video, null, 0, false).hasAny()).isFalse();
        }

        @Test
        @DisplayName("should return all 2500 items once with a full tied boundary on the next page when following untilMs")
        void pages() {
            for (int batch = 0; batch < 5; batch++) {
                archive.save(video, IntStream.range(batch * 500, (batch + 1) * 500)
                        .mapToObj(i -> message(4000 + i / 3, i)).toList());
            }
            var first = service.chat(video, null, 0, false);
            assertThat(first.items()).hasSize(999);
            assertThat(first.untilMs()).isEqualTo(1333);
            var next = service.chat(video, null, first.untilMs(), false);
            var last = service.chat(video, null, next.untilMs(), false);
            var all = new ArrayList<>(first.items());
            all.addAll(next.items());
            all.addAll(last.items());
            assertThat(all).extracting(ReplayChatItem::text)
                    .containsExactlyElementsOf(IntStream.range(0, 2500).mapToObj(i -> "글" + i).toList());
        }

        @Test
        @DisplayName("should advance one millisecond when over a thousand items share one position")
        void tied() {
            seed(1200);
            round.move();
            var first = service.chat(video, null, 0, false);
            assertThat(first.items()).hasSize(1000);
            assertThat(first.untilMs()).isEqualTo(2001);
            assertThat(service.chat(video, null, 2001, false).items()).isEmpty();
        }

        @Test
        @DisplayName("should prepend the last fifty mixed items before the cursor when seeking and omit them on continuation")
        void before() {
            archive.save(video, IntStream.rangeClosed(1, 52).mapToObj(i -> message(4000 + i, i)).toList());
            donate(4050);
            var items = service.chat(video, null, 1052, true).items();
            assertThat(items).hasSize(51);
            assertThat(items.getFirst().text()).isEqualTo("글3");
            assertThat(items.get(48).text()).isEqualTo("응원");
            assertThat(items.getLast().text()).isEqualTo("글52");
            assertThat(service.chat(video, null, 1052, false).items()).containsExactly(items.getLast());
        }

        @Test
        @DisplayName("should reject negative positions and hide private processing and missing videos from outsiders while allowing the owner")
        void visibility() throws Exception {
            String path = "/api/videos/" + video + "/chat";
            mvc.perform(get(path).param("fromMs", "-1")).andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.code").value("INVALID_INPUT"));
            archive.save(video, List.of(message(5000, 1)));
            db.update("UPDATE video SET is_public=0 WHERE id=?", video);
            mvc.perform(asOwner(get(path))).andExpect(status().isOk()).andExpect(jsonPath("$.items[0].text").value("글1"));
            var outsider = UsernamePasswordAuthenticationToken.authenticated(new LoginMember(viewer, Role.MEMBER), null, List.of());
            for (String state : List.of("READY", "PROCESSING")) {
                db.update("UPDATE video SET status=? WHERE id=?", state, video);
                mvc.perform(get(path).with(authentication(outsider))).andExpect(status().isNotFound())
                        .andExpect(jsonPath("$.code").value("VIDEO_NOT_FOUND"));
            }
            mvc.perform(get("/api/videos/0/chat")).andExpect(status().isNotFound())
                    .andExpect(jsonPath("$.code").value("VIDEO_NOT_FOUND"));
        }

        @Test
        @DisplayName("should return only donations for old replays and no chat for uploads or missing recording times")
        void oldReplay() {
            donate(5000);
            assertThat(service.chat(video, null, 0, false).items()).extracting(ReplayChatItem::type).containsExactly("DONATION");
            for (String change : List.of("kind='UPLOAD'", "kind='REPLAY',recorded_from=NULL")) {
                db.update("UPDATE video SET " + change + " WHERE id=?", video);
                var page = service.chat(video, null, 0, false);
                assertThat(page.items()).isEmpty();
                assertThat(page.hasAny()).isFalse();
            }
        }
    }

    @Nested
    class Restrict {
        @Test
        @DisplayName("should hide prior chats and donations across replays even after release including a pending batch but preserve later and other channel items")
        void hide() throws Exception {
            long older = replay(channel);
            long other = replay(channel(viewer));
            archive.save(older, List.of(message(5000, 1)));
            archive.save(other, List.of(message(5000, 1)));
            donate(5000);
            add(5000, 1);
            String path = "/api/studio/chat-restrictions";
            mvc.perform(asOwner(post(path).header("Origin", "http://localhost:8000").contentType("application/json")
                    .content("{\"memberId\":" + viewer + ",\"duration\":\"TEN_MINUTES\"}")))
                    .andExpect(status().isOk()).andExpect(jsonPath("$.memberId").value(viewer));
            mvc.perform(asOwner(delete(path + "/" + viewer).header("Origin", "http://localhost:8000")))
                    .andExpect(status().isNoContent());
            round.move();
            assertThat(count()).isEqualTo(1);
            assertThat(service.chat(video, null, 0, false).items()).isEmpty();
            assertThat(service.chat(older, null, 0, false).items()).isEmpty();
            assertThat(service.chat(other, null, 0, false).items()).hasSize(1);
            db.update("UPDATE video SET recorded_from=SYSTIMESTAMP WHERE id=?", video);
            archive.save(video, List.of(new StoredChat(Instant.now().plusSeconds(20).toEpochMilli(), 2, viewer,
                    "그때", "새 글", false)));
            assertThat(service.chat(video, null, 0, false).items()).extracting(ReplayChatItem::text).containsExactly("새 글");
        }
    }

    @Nested
    class Move {
        private void overlap(Runnable second) throws Exception {
            var entered = new CountDownLatch(1);
            var resume = new CountDownLatch(1);
            doAnswer(call -> {
                entered.countDown();
                if (!resume.await(15, TimeUnit.SECONDS)) throw new AssertionError("batch stalled");
                saved.save(call.getArgument(0), call.getArgument(1));
                return null;
            }).doAnswer(delegatesTo(saved)).when(archive).save(eq(video), anyList());
            try (var pool = Executors.newFixedThreadPool(2)) {
                var first = pool.submit(round::move);
                try {
                    assertThat(entered.await(10, TimeUnit.SECONDS)).isTrue();
                    second.run();
                } finally {
                    resume.countDown();
                }
                first.get(15, TimeUnit.SECONDS);
            }
        }

        @Test
        @DisplayName("should store each of 1200 messages once and retain the latest hundred when two workers overlap after lock expiry")
        void competing() throws Exception {
            seed(1200);
            overlap(() -> {
                redis.delete("chat:logs:lock");
                round.move();
                verifySaved(1200);
            });
            round.move();
            verifySaved(1200);
        }

        @Test
        @DisplayName("should resume after a committed batch and a database outage without duplicating messages or stopping delivery")
        void recover() {
            db.update("UPDATE broadcast SET ended_at=NULL WHERE id=?", broadcast);
            db.update("UPDATE video SET status='RECORDING' WHERE id=?", video);
            seed(1200);
            doAnswer(call -> {
                saved.save(call.getArgument(0), call.getArgument(1));
                throw new DataAccessResourceFailureException("stopped after commit");
            }).doThrow(new DataAccessResourceFailureException("offline")).doAnswer(delegatesTo(saved))
                    .when(archive).save(eq(video), anyList());
            round.move();
            assertThat(count()).isEqualTo(500);
            assertThat(redis.opsForStream().size(stream)).isEqualTo(1200L);
            round.move();
            assertThat(count()).isEqualTo(500);
            chat.send(channel, viewer, login(), "한".repeat(200), false);
            round.move();
            assertThat(count()).isEqualTo(1201);
            assertThat(redis.opsForStream().size(stream)).isEqualTo(100L);
            assertThat(db.queryForObject("SELECT text FROM chat_message WHERE video_id=? AND sent_ms>?", String.class,
                    video, base + 5000)).isEqualTo("한".repeat(200));
        }

        @Test
        @DisplayName("should keep recent chat without saving unrecorded messages and stop at the ten second grace boundary")
        void recordingWindow() {
            db.update("UPDATE video SET recording_started_at=NULL WHERE id=?", video);
            seed(101);
            round.move();
            assertThat(count()).isZero();
            assertThat(redis.opsForStream().size(stream)).isEqualTo(100L);
            redis.delete(stream);
            db.update("UPDATE video SET recording_started_at=?,recording_stopped_at=? WHERE id=?",
                    Timestamp.from(start), Timestamp.from(start.plusSeconds(10)), video);
            add(19999, 1);
            add(20000, 2);
            add(20001, 3);
            round.move();
            assertThat(count()).isEqualTo(2);
            assertThat(redis.opsForStream().size(stream)).isEqualTo(3L);
        }

        @Test
        @DisplayName("should clear closed streams only after processing all messages and keep a replacement live")
        void completed() {
            seed(1200);
            redis.opsForValue().set(live, "9999999");
            round.move();
            assertThat(count()).isEqualTo(1200);
            assertThat(redis.hasKey(stream)).isFalse();
            assertThat(redis.opsForSet().isMember("chat:logs", entry)).isFalse();
            assertThat(redis.opsForValue().get(live)).isEqualTo("9999999");
        }

        @Test
        @DisplayName("should avoid orphan rows when deletion overtakes a pending batch and when a failed replay expires")
        void deletion() throws Exception {
            seed(1200);
            redis.delete(live);
            overlap(() -> {
                studio.delete(owner, video);
                worker.runOnce();
                assertThat(db.queryForObject("SELECT COUNT(*) FROM video WHERE id=?", Integer.class, video)).isZero();
            });
            round.move();
            assertThat(count()).isZero();
            assertThat(redis.hasKey(stream)).isFalse();
            video = replay(channel);
            archive.save(video, List.of(message(5000, 1)));
            db.update("UPDATE video SET status='FAILED',failure_reason='STORE_FAILED',processing_base_at=? WHERE id=?",
                    Timestamp.from(start.minusSeconds(86400)), video);
            cleanup.sweep(start);
            assertThat(count()).isZero();
        }

        @Test
        @DisplayName("should remove chat in batches for owner deletion quota eviction and short replays but keep the full minute")
        void delete() {
            seed(1200);
            round.move();
            verifySaved(1200);
            studio.delete(owner, video);
            worker.runOnce();
            assertThat(count()).isZero();
            assertThat(db.queryForObject("SELECT COUNT(*) FROM video WHERE id=?", Integer.class, video)).isZero();
        }

        @Test
        @DisplayName("should discard the oldest entries and log only counts and broadcast ids when one stream exceeds eight MiB or all exceed forty MiB")
        void memory() {
            String session = login();
            var logger = (ch.qos.logback.classic.Logger) org.slf4j.LoggerFactory.getLogger(ChatLogRound.class);
            var logs = new ch.qos.logback.core.read.ListAppender<ch.qos.logback.classic.spi.ILoggingEvent>();
            logs.start();
            logger.addAppender(logs);
            try {
                for (int i = 0; i < 7; i++) {
                    long number = broadcast + 10000000 + i;
                    String key = "chat:log:" + number;
                    streams.add(key);
                    redis.opsForSet().add("chat:logs", channel + ":" + number);
                    redis.execute(org.springframework.data.redis.core.script.RedisScript.of("""
                            for i = 1, tonumber(ARGV[1]) do
                                redis.call('XADD',KEYS[1],'*','text',ARGV[2] .. i,'nickname','비공개')
                            end
                            return 1
                            """, Long.class), List.of(key), i == 0 ? "2500" : "1800", "내용".repeat(640));
                }
                round.move();
                assertThat(redis.opsForStream().size(streams.get(1))).isLessThanOrEqualTo(1250);
                assertThat(streams.subList(2, 8)).anySatisfy(key ->
                        assertThat(redis.opsForStream().size(key)).isLessThanOrEqualTo(900));
                assertThat(logs.list).anySatisfy(event -> {
                    assertThat(event.getLevel()).isEqualTo(ch.qos.logback.classic.Level.WARN);
                    assertThat(event.getFormattedMessage()).contains(String.valueOf(broadcast + 10000000), "1250");
                });
                assertThat(logs.list).allSatisfy(event -> assertThat(event.getFormattedMessage()).doesNotContain("비공개", "내용"));
                assertThat(sessions.findById(session)).isNotNull();
                chat.send(channel, viewer, session, "연결", false);
                assertThat(redis.opsForStream().size(stream)).isEqualTo(1L);
            } finally {
                logger.detachAppender(logs);
                for (int i = 0; i < 7; i++) {
                    long number = broadcast + 10000000 + i;
                    redis.opsForSet().remove("chat:logs", channel + ":" + number);
                    redis.delete("chat:log:stats:" + number);
                }
            }
        }

        @Test
        @DisplayName("should recover pending entries when one stream fails and preserve newer messages written during a round")
        void snapshot() throws Exception {
            seed(1200);
            String broken = "chat:log:" + (broadcast + 10000000);
            streams.add(broken);
            redis.opsForValue().set(broken, "wrong type");
            redis.opsForSet().add("chat:logs", channel + ":" + (broadcast + 10000000));
            try {
                overlap(() -> add(6000, 1201));
                assertThat(count()).isEqualTo(1200);
                assertThat(redis.opsForStream().size(stream)).isEqualTo(101L);
                round.move();
                verifySaved(1201);
            } finally {
                redis.opsForSet().remove("chat:logs", channel + ":" + (broadcast + 10000000));
            }
        }
    }
}
