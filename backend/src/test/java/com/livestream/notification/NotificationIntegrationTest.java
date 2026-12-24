package com.livestream.notification;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;
import static org.junit.jupiter.api.Assertions.assertAll;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.livestream.TestcontainersConfiguration;
import com.livestream.UniqueSuffix;
import com.livestream.broadcast.BroadcastService;
import com.livestream.chat.ChatService;
import com.livestream.follow.FollowService;
import com.livestream.member.LoginMember;
import com.livestream.member.Role;
import io.lettuce.core.RedisException;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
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
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.data.redis.RedisSystemException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.session.Session;
import org.springframework.session.SessionRepository;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

@SpringBootTest
@AutoConfigureMockMvc
@Import(TestcontainersConfiguration.class)
class NotificationIntegrationTest {
    private static final String INBOX = "/api/me/notifications";
    private static final String FOLLOW = "/api/channels/{id}/follow";
    private static final String SETTINGS = FOLLOW + "/notifications";
    private static final String ORIGIN = "http://localhost:8000";

    @Autowired JdbcTemplate db;
    @Autowired NotificationService service;
    @Autowired NotificationMapper mapper;
    @Autowired FollowService follows;
    @Autowired MockMvc mvc;
    @Autowired StringRedisTemplate redis;
    @Autowired BroadcastService broadcasts;
    @Autowired ChatService chat;
    @Autowired SessionRepository<?> sessions;

    private long owner;
    private long channel;
    private long viewer;
    private LocalDateTime now;

    @BeforeEach
    void prepare() {
        owner = member();
        channel = channel(owner);
        viewer = member();
        now = db.queryForObject("SELECT CAST(SYSTIMESTAMP AS TIMESTAMP) FROM dual", LocalDateTime.class);
    }

    private long member() {
        String name = "알림" + UniqueSuffix.next();
        db.update("INSERT INTO member(email, password_hash, nickname, role) VALUES (?, 'x', ?, 'MEMBER')",
                name + "@example.com", name);
        return number("SELECT id FROM member WHERE nickname = ?", name);
    }

    private long channel(long memberId) {
        db.update("INSERT INTO channel(member_id, name) VALUES (?, '원래')", memberId);
        return number("SELECT id FROM channel WHERE member_id = ?", memberId);
    }

    private long number(String sql, Object... args) {
        return db.queryForObject(sql, Long.class, args);
    }

    private long start(long channelId, LocalDateTime start, LocalDateTime end) {
        db.update("INSERT INTO broadcast(channel_id, started_at, ended_at) VALUES (?, ?, ?)", channelId, start, end);
        return number("SELECT MAX(id) FROM broadcast WHERE channel_id = ?", channelId);
    }

    private long live() {
        return start(channel, now, null);
    }

    private void follow(long memberId) {
        follows.follow(memberId, channel);
    }

    private NotificationMapper frozen() {
        NotificationMapper frozen = spy(mapper);
        doReturn(now).when(frozen).databaseNow();
        return frozen;
    }

    private void run() {
        new NotificationScheduler(frozen(), service, mock(NotificationPublisher.class)).run();
    }

    private List<Long> recipients(long id) {
        return db.queryForList("SELECT member_id FROM notification WHERE broadcast_id = ?", Long.class, id);
    }

    private long notices(long id) {
        return number("SELECT COUNT(*) FROM broadcast_notice WHERE broadcast_id = ?", id);
    }

    private void together(Runnable action) throws Exception {
        var barrier = new CyclicBarrier(2);
        try (var pool = Executors.newFixedThreadPool(2)) {
            var tasks = java.util.stream.IntStream.range(0, 2).mapToObj(i -> pool.submit(() -> {
                barrier.await(10, TimeUnit.SECONDS);
                action.run();
                return null;
            })).toList();
            for (var task : tasks) task.get(30, TimeUnit.SECONDS);
        }
    }

    private ResultActions request(long memberId, MockHttpServletRequestBuilder request) throws Exception {
        var login = new UsernamePasswordAuthenticationToken(new LoginMember(memberId, Role.MEMBER), null, List.of());
        return mvc.perform(request.with(authentication(login)).header("Origin", ORIGIN));
    }

    private ResultActions read(long memberId, String json) throws Exception {
        return request(memberId, put(INBOX + "/read").contentType("application/json").content(json));
    }

    private void requireSchema() {
        assertThat(number("SELECT COUNT(*) FROM user_tables WHERE table_name IN ('BROADCAST_NOTICE','NOTIFICATION')"))
                .as("notification tables").isEqualTo(2);
    }

    private void activate(long memberId, LocalDateTime since) {
        requireSchema();
        db.update("INSERT INTO follow(member_id, channel_id, notify_since) VALUES (?, ?, ?)", memberId, channel, since);
    }

    private void deliver(long memberId, long id) {
        db.update("INSERT INTO notification(member_id, broadcast_id) VALUES (?, ?)", memberId, id);
    }

    private long notice(LocalDateTime createdAt) {
        requireSchema();
        long id = start(channel, createdAt, createdAt);
        db.update("INSERT INTO broadcast_notice(broadcast_id, channel_id, started_at, created_at) VALUES (?,?,?,?)",
                id, channel, createdAt, createdAt);
        return id;
    }

    private List<Long> seed(int count) {
        requireSchema();
        db.update("""
                INSERT INTO broadcast(channel_id, started_at, ended_at)
                SELECT ?, SYSTIMESTAMP, SYSTIMESTAMP FROM dual CONNECT BY level <= ?
                """, channel, count);
        db.update("""
                INSERT INTO broadcast_notice(broadcast_id, channel_id, started_at)
                SELECT id, channel_id, started_at FROM broadcast WHERE channel_id = ?
                """, channel);
        db.update("""
                INSERT INTO notification(member_id, broadcast_id)
                SELECT ?, id FROM broadcast WHERE channel_id = ?
                """, viewer, channel);
        return db.queryForList("SELECT id FROM broadcast WHERE channel_id = ? ORDER BY id DESC", Long.class, channel);
    }

    @Nested
    class Generate {
        @Test
        @DisplayName("should skip an expired broadcast when a latch pauses the worker after candidate selection at nine minutes and fifty nine seconds until the database clock passes ten minutes")
        void expiresWhileWaiting() throws Exception {
            activate(viewer, now.minusHours(1));
            LocalDateTime startedAt = now.minusSeconds(599);
            long id = start(channel, startedAt, null);
            var selected = new CountDownLatch(1);
            var resume = new CountDownLatch(1);
            var worker = frozen();
            doAnswer(call -> {
                List<Long> pending = mapper.findPending(call.getArgument(0));
                assertThat(pending).contains(id);
                selected.countDown();
                assertThat(resume.await(10, TimeUnit.SECONDS)).isTrue();
                return List.of(id);
            }).when(worker).findPending(now.minusMinutes(10));
            try (var pool = Executors.newSingleThreadExecutor()) {
                var task = pool.submit(new NotificationScheduler(worker, service, mock(NotificationPublisher.class))::run);
                try {
                    assertThat(selected.await(5, TimeUnit.SECONDS)).isTrue();
                    await().atMost(5, TimeUnit.SECONDS).until(() -> mapper.databaseNow().isAfter(startedAt.plusMinutes(10)));
                    assertThat(task.isDone()).isFalse();
                } finally {
                    resume.countDown();
                }
                task.get(10, TimeUnit.SECONDS);
            }
            assertThat(notices(id)).isZero();
            assertThat(recipients(id)).isEmpty();
        }

        @Test
        @DisplayName("should deliver once to only two enabled followers when one follower is muted and another member does not follow")
        void enabledOnly() throws Exception {
            long second = member();
            long muted = member();
            member();
            follow(viewer);
            follow(second);
            follow(muted);
            request(muted, delete(SETTINGS, channel)).andExpect(status().isNoContent());
            now = mapper.databaseNow();
            long id = live();
            run();
            assertThat(recipients(id)).containsExactlyInAnyOrder(viewer, second);
        }

        @Test
        @DisplayName("should exclude late follows and reactivations when a broadcast has already started")
        void late() throws Exception {
            long late = member();
            activate(late, null);
            long id = start(channel, now.minusSeconds(1), null);
            follow(viewer);
            request(late, put(SETTINGS, channel)).andExpect(status().isNoContent());
            run();
            assertThat(notices(id)).isOne();
            assertThat(recipients(id)).isEmpty();
        }

        @Test
        @DisplayName("should exclude withdrawn and muted followers when they opt out before delivery")
        void optOut() throws Exception {
            long muted = member();
            follow(viewer);
            follow(muted);
            now = db.queryForObject("SELECT CAST(SYSTIMESTAMP AS TIMESTAMP) FROM dual", LocalDateTime.class);
            long id = live();
            follows.unfollow(viewer, channel);
            request(muted, delete(SETTINGS, channel)).andExpect(status().isNoContent());
            run();
            assertThat(notices(id)).isOne();
            assertThat(recipients(id)).isEmpty();
        }

        @Test
        @DisplayName("should notify demo followers when a short broadcast has already ended")
        void demo() throws Exception {
            db.update("UPDATE channel SET demo = 1 WHERE id = ?", channel);
            activate(viewer, now.minusMinutes(2));
            long id = start(channel, now.minusMinutes(1), now);
            run();
            assertThat(recipients(id)).containsExactly(viewer);
        }

        @Test
        @DisplayName("should notify when only another channel recently ended a broadcast")
        void unrelated() throws Exception {
            activate(viewer, now);
            start(channel(member()), now.minusMinutes(1), now.minusSeconds(1));
            long id = live();
            run();
            assertThat(recipients(id)).containsExactly(viewer);
        }

        @Test
        @DisplayName("should include equal times but exclude one second later when comparing activation with broadcast start")
        void startBoundary() throws Exception {
            activate(viewer, now);
            activate(member(), now.plusSeconds(1));
            long id = live();
            run();
            assertThat(recipients(id)).containsExactly(viewer);
        }

        @Test
        @DisplayName("should suppress the restart when the previous broadcast ended 9 minutes 59 seconds earlier")
        void restartAfter599() throws Exception {
            activate(viewer, now.minusHours(1));
            start(channel, now.minusHours(1), now.minusSeconds(599));
            long id = live();
            run();
            assertThat(recipients(id)).isEmpty();
        }

        @Test
        @DisplayName("should deliver the restart when the previous broadcast ended exactly 10 minutes earlier")
        void restartAfter600() throws Exception {
            activate(viewer, now.minusHours(1));
            start(channel, now.minusHours(1), now.minusSeconds(600));
            long id = live();
            run();
            assertThat(recipients(id)).containsExactly(viewer);
        }

        @Test
        @DisplayName("should deliver once per member when two workers compete and run again")
        void race() throws Exception {
            long second = member();
            activate(viewer, now);
            activate(second, now);
            long id = live();
            together(NotificationIntegrationTest.this::run);
            run();
            assertThat(notices(id)).isOne();
            assertThat(recipients(id)).containsExactlyInAnyOrder(viewer, second);
        }

        @Test
        @DisplayName("should reject duplicate records and orphan deliveries when writing directly to the database")
        void constraints() throws Exception {
            long id = notice(now);
            deliver(viewer, id);
            assertThatThrownBy(() -> deliver(viewer, id)).isInstanceOf(DuplicateKeyException.class)
                    .hasMessageContaining("PK_NOTIFICATION");
            assertThatThrownBy(() -> db.update("""
                    INSERT INTO broadcast_notice(broadcast_id,channel_id,started_at) VALUES (?,?,?)
                    """, id, channel, now)).isInstanceOf(DuplicateKeyException.class).hasMessageContaining("PK_BROADCAST_NOTICE");
            long orphan = live();
            assertThatThrownBy(() -> deliver(viewer, orphan)).isInstanceOf(DataIntegrityViolationException.class)
                    .hasMessageContaining("FK_NOTIFICATION_NOTICE");
        }

        @Test
        @DisplayName("should deliver a missing notice when the broadcast is 9 minutes 59 seconds old")
        void retryAfter599() throws Exception {
            activate(viewer, now.minusHours(1));
            long id = start(channel, now.minusSeconds(599), null);
            run();
            assertThat(notices(id)).isEqualTo(1);
            assertThat(recipients(id)).containsExactly(viewer);
        }

        @Test
        @DisplayName("should stop retrying when the broadcast is exactly 10 minutes old")
        void retryAfter600() throws Exception {
            activate(viewer, now.minusHours(1));
            long id = start(channel, now.minusSeconds(600), null);
            run();
            assertThat(notices(id)).isEqualTo(0);
            assertThat(recipients(id)).isEmpty();
        }

        private void failDelivery(long id, Runnable action) {
            db.execute("ALTER TABLE notification ADD CONSTRAINT ck_test_delivery CHECK (broadcast_id <> " + id + ")");
            try {
                action.run();
            } finally {
                db.execute("ALTER TABLE notification DROP CONSTRAINT ck_test_delivery");
            }
        }

        @Test
        @DisplayName("should roll back a failed broadcast and finish the other then deliver once to everyone when retrying")
        void retryFailed() throws Exception {
            long second = member();
            activate(viewer, now);
            activate(second, now);
            long id = live();
            long other = channel(member());
            follows.follow(viewer, other);
            long good = start(other, mapper.databaseNow(), null);
            now = mapper.databaseNow();
            failDelivery(id, NotificationIntegrationTest.this::run);
            assertThat(notices(id)).isZero();
            assertThat(recipients(id)).isEmpty();
            assertThat(recipients(good)).containsExactly(viewer);
            run();
            assertThat(recipients(id)).containsExactlyInAnyOrder(viewer, second);
            assertThat(recipients(good)).containsExactly(viewer);
        }

        @Test
        @DisplayName("should keep broadcast start viewing and chat functional when notification creation fails")
        void independent() throws Exception {
            activate(viewer, now.minusMinutes(1));
            broadcasts.onAvailable("live/" + channel);
            long id = number("SELECT id FROM broadcast WHERE channel_id = ? AND ended_at IS NULL", channel);
            now = mapper.databaseNow();
            failDelivery(id, NotificationIntegrationTest.this::run);
            assertThat(notices(id)).isZero();
            mvc.perform(get("/api/channels/{id}", channel)).andExpect(status().isOk())
                    .andExpect(jsonPath("$.live").value(true));
            @SuppressWarnings("unchecked")
            var repository = (SessionRepository<Session>) sessions;
            Session session = repository.createSession();
            repository.save(session);
            Object result = chat.send(channel, viewer, session.getId(), "테스트", false);
            assertThat(result).hasFieldOrPropertyWithValue("message", null);
            assertThat(result.toString()).isEqualTo("SENT");
        }
    }

    @Nested
    @ExtendWith(OutputCaptureExtension.class)
    class PublishFailure {
        private final StringRedisTemplate offline = mock(StringRedisTemplate.class);

        // Redis가 끊긴 동안 거절된 명령은 이 모양으로 온다(RedisConfig)
        private void runOffline() {
            doThrow(new RedisSystemException("rejected", new RedisException("Currently not connected. Commands are rejected.")))
                    .when(offline).convertAndSend(anyString(), any());
            new NotificationScheduler(frozen(), service,
                    new NotificationPublisher(mapper, offline, new ObjectMapper().findAndRegisterModules())).run();
        }

        private void assertAttempted(long broadcastId) {
            verify(offline).convertAndSend(eq("notification:new"),
                    argThat(body -> body.toString().contains("\"broadcastId\":" + broadcastId + ",")));
        }

        @Test
        @DisplayName("should keep every created notification and process the next broadcast when publishing fails")
        void keepsNotifications(CapturedOutput output) {
            activate(viewer, now.minusHours(1));
            long otherChannel = channel(member());
            db.update("INSERT INTO follow(member_id, channel_id, notify_since) VALUES (?, ?, ?)",
                    viewer, otherChannel, now.minusHours(1));
            long first = live();
            long second = start(otherChannel, now, null);

            runOffline();

            assertAttempted(first);
            assertAttempted(second);
            assertThat(service.unread(viewer).broadcastIds()).containsExactly(second, first);
            assertThat(output.getAll()).contains("발행 실패 broadcastId=" + first, "발행 실패 broadcastId=" + second)
                    .doesNotContain("생성 실패 broadcastId=" + first, "생성 실패 broadcastId=" + second);
        }

        @Test
        @DisplayName("should keep broadcast viewing and chat functional when publishing fails")
        void independent() throws Exception {
            activate(viewer, now.minusMinutes(1));
            broadcasts.onAvailable("live/" + channel);
            now = mapper.databaseNow();

            runOffline();

            assertAttempted(number("SELECT id FROM broadcast WHERE channel_id = ?", channel));
            mvc.perform(get("/api/channels/{id}", channel)).andExpect(status().isOk())
                    .andExpect(jsonPath("$.live").value(true));
            @SuppressWarnings("unchecked")
            var repository = (SessionRepository<Session>) sessions;
            Session session = repository.createSession();
            repository.save(session);
            Object result = chat.send(channel, viewer, session.getId(), "테스트", false);
            assertThat(result.toString()).isEqualTo("SENT");
        }
    }

    @Nested
    class Inbox {
        @Test
        @DisplayName("should return INVALID_INPUT and leave broadcast seven unread when the request contains the fractional ID 7.9")
        void fractionalId() throws Exception {
            long id = notice(now);
            deliver(viewer, id);
            var response = read(viewer, "{\"broadcastIds\":[7.9," + id + ".9]}");
            long unread = number("SELECT COUNT(*) FROM notification WHERE member_id = ? AND broadcast_id = ? AND read_at IS NULL",
                    viewer, id);
            assertAll(() -> response.andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("INVALID_INPUT")),
                    () -> assertThat(unread).isOne());
        }

        @Test
        @DisplayName("should keep the saved title and use the current channel name for missing titles when a channel is renamed")
        void savedTitle() throws Exception {
            activate(viewer, now.minusHours(1));
            long first = start(channel, now.minusMinutes(5), now.minusMinutes(4));
            service.create(first);
            db.update("UPDATE channel SET title = '시작' WHERE id = ?", channel);
            long second = live();
            service.create(second);
            db.update("UPDATE channel SET title = '변경', name = '새이름' WHERE id = ?", channel);
            var items = service.list(viewer, null).items();
            assertThat(items).extracting(NotificationItem::channelName).containsExactly("새이름", "새이름");
            assertThat(items).extracting(NotificationItem::title).containsExactly("시작", "새이름의 방송");
            assertThat(items.getFirst().startedAt()).isEqualTo(now.atOffset(ZoneOffset.UTC));
        }

        @Test
        @DisplayName("should persist a common read time for three items when the member returns")
        void persistent() throws Exception {
            var ids = seed(3);
            var read = service.markRead(viewer, ids);
            assertThat(read.readAt()).isNotNull();
            assertThat(service.list(viewer, null).items()).extracting(NotificationItem::readAt)
                    .containsOnly(read.readAt());
            assertThat(service.unread(viewer).broadcastIds()).isEmpty();
        }

        @Test
        @DisplayName("should leave another inbox and unread count untouched when one member lists and reads shared broadcast numbers")
        void isolation() throws Exception {
            long other = member();
            long shared = notice(now);
            long privateId = notice(now);
            deliver(viewer, shared);
            deliver(other, shared);
            deliver(other, privateId);
            request(viewer, get(INBOX)).andExpect(status().isOk())
                    .andExpect(jsonPath("$.items.length()").value(1))
                    .andExpect(jsonPath("$.items[0].broadcastId").value(shared))
                    .andExpect(jsonPath("$.unreadBroadcastIds.length()").value(1));
            read(viewer, "{\"broadcastIds\":[" + shared + "," + privateId + "]}").andExpect(status().isOk())
                    .andExpect(jsonPath("$.readAt").isString());
            assertThat(service.unread(viewer).broadcastIds()).isEmpty();
            assertThat(service.unread(other).broadcastIds()).containsExactly(privateId, shared);
            assertThat(service.list(other, null).items()).extracting(NotificationItem::readAt).containsOnlyNulls();
        }

        @Test
        @DisplayName("should report no more items when there are exactly 20 deliveries")
        void fullPage() throws Exception {
            var ids = seed(20);
            var page = service.list(viewer, null);
            assertThat(page.items()).extracting(NotificationItem::broadcastId).containsExactlyElementsOf(ids);
            assertThat(page.hasMore()).isFalse();
        }

        @Test
        @DisplayName("should return the newest 20 then the last item without overlap when there are 21 deliveries")
        void nextPage() throws Exception {
            var ids = seed(21);
            var first = service.list(viewer, null);
            assertThat(first.items()).extracting(NotificationItem::broadcastId).containsExactlyElementsOf(ids.subList(0, 20));
            assertThat(first.hasMore()).isTrue();
            var next = service.list(viewer, ids.get(19));
            assertThat(next.items()).extracting(NotificationItem::broadcastId).containsExactly(ids.getLast());
            assertThat(next.hasMore()).isFalse();
        }

        @Test
        @DisplayName("should include every unread ID from the first query only when more than 100 are unread")
        void snapshot() throws Exception {
            var ids = seed(102);
            service.markRead(viewer, List.of(ids.getFirst()));
            assertThat(service.list(viewer, null).unreadBroadcastIds())
                    .containsExactlyInAnyOrderElementsOf(ids.subList(1, 102));
            assertThat(service.list(viewer, ids.get(19)).unreadBroadcastIds()).isEmpty();
        }

        @Test
        @DisplayName("should leave smaller and larger late IDs unread when they arrive between listing and marking")
        void lateIds() throws Exception {
            long small = notice(now);
            long seen = notice(now);
            deliver(viewer, seen);
            var snapshot = service.list(viewer, null);
            long large = notice(now);
            deliver(viewer, small);
            deliver(viewer, large);
            service.markRead(viewer, snapshot.unreadBroadcastIds());
            request(viewer, get(INBOX + "/unread")).andExpect(status().isOk())
                    .andExpect(jsonPath("$.broadcastIds.length()").value(2))
                    .andExpect(jsonPath("$.broadcastIds[0]").value(large))
                    .andExpect(jsonPath("$.broadcastIds[1]").value(small));
        }

        @Test
        @DisplayName("should return null and preserve the original read time when the same IDs are submitted again")
        void repeatRead() throws Exception {
            var ids = seed(1);
            var first = service.markRead(viewer, ids);
            assertThat(first.readAt()).isNotNull();
            assertThat(service.markRead(viewer, ids).readAt()).isNull();
            assertThat(service.list(viewer, null).items().getFirst().readAt()).isEqualTo(first.readAt());
        }

        @Test
        @DisplayName("should mark all selected unread items when there are 1001 IDs")
        void large() throws Exception {
            var ids = seed(1001);
            var marked = service.markRead(viewer, ids);
            assertThat(marked.readAt()).isNotNull();
            assertThat(number("SELECT COUNT(read_at) FROM notification WHERE member_id = ?", viewer)).isEqualTo(1001);
            assertThat(number("SELECT COUNT(DISTINCT read_at) FROM notification WHERE member_id = ?", viewer)).isOne();
        }

        @Test
        @DisplayName("should return the newest 100 IDs in descending order when 101 are unread")
        void cap() throws Exception {
            var ids = seed(101);
            assertThat(service.unread(viewer).broadcastIds()).containsExactlyElementsOf(ids.subList(0, 100));
        }

        @Test
        @DisplayName("should accept ID one and before one when using the minimum valid number")
        void minimum() throws Exception {
            request(viewer, get(INBOX).param("before", "1")).andExpect(status().isOk())
                    .andExpect(jsonPath("$.items").isEmpty());
            read(viewer, "{\"broadcastIds\":[1]}").andExpect(status().isOk())
                    .andExpect(jsonPath("$.readAt").value(org.hamcrest.Matchers.nullValue()));
        }

        @Test
        @DisplayName("should reject absent empty null or nonpositive IDs when marking notifications")
        void invalidIds() throws Exception {
            for (String json : List.of("{}", "{\"broadcastIds\":null}", "{\"broadcastIds\":[]}",
                    "{\"broadcastIds\":[null]}", "{\"broadcastIds\":[1,0]}", "{\"broadcastIds\":[-1]}")) {
                read(viewer, json).andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("INVALID_INPUT"));
            }
        }

        @Test
        @DisplayName("should reject before zero when requesting the next page")
        void zero() throws Exception {
            request(viewer, get(INBOX).param("before", "0")).andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.code").value("INVALID_INPUT"));
        }

        @Test
        @DisplayName("should reject all three inbox operations when unauthenticated")
        void anonymous() throws Exception {
            for (var req : List.of(get(INBOX), get(INBOX + "/unread"),
                    put(INBOX + "/read").contentType("application/json").content("{\"broadcastIds\":[1]}"))) {
                mvc.perform(req.header("Origin", ORIGIN)).andExpect(status().isUnauthorized())
                        .andExpect(jsonPath("$.code").value("UNAUTHENTICATED"));
            }
        }
    }

    @Nested
    class Settings {
        private void statusOf(long memberId, boolean following, boolean notifying) throws Exception {
            request(memberId, get(FOLLOW, channel)).andExpect(status().isOk())
                    .andExpect(jsonPath("$.following").value(following))
                    .andExpect(jsonPath("$.notifying").value(notifying));
        }

        private void reject(long actor, long id, int httpStatus, String code) throws Exception {
            for (var req : List.of(put(SETTINGS, id), delete(SETTINGS, id))) {
                request(actor, req).andExpect(status().is(httpStatus)).andExpect(jsonPath("$.code").value(code));
            }
        }

        @Test
        @DisplayName("should persist mute and reactivation across requests and default to enabled when following again")
        void rejoin() throws Exception {
            follow(viewer);
            statusOf(viewer, true, true);
            request(viewer, delete(SETTINGS, channel)).andExpect(status().isNoContent());
            statusOf(viewer, true, false);
            request(viewer, put(SETTINGS, channel)).andExpect(status().isNoContent());
            statusOf(viewer, true, true);
            request(viewer, delete(SETTINGS, channel)).andExpect(status().isNoContent());
            follows.unfollow(viewer, channel);
            follow(viewer);
            statusOf(viewer, true, true);
        }

        @Test
        @DisplayName("should preserve delivered items and other members settings when muting and unfollowing")
        void retain() throws Exception {
            long other = member();
            follow(viewer);
            follow(other);
            long id = notice(now);
            deliver(viewer, id);
            request(viewer, delete(SETTINGS, channel)).andExpect(status().isNoContent());
            statusOf(viewer, true, false);
            statusOf(other, true, true);
            assertThat(service.unread(viewer).broadcastIds()).containsExactly(id);
            follows.unfollow(viewer, channel);
            assertThat(service.unread(viewer).broadcastIds()).containsExactly(id);
        }

        @Test
        @DisplayName("should preserve activation time when already enabled and allow repeated mute")
        void repeat() throws Exception {
            activate(viewer, now.minusHours(1));
            request(viewer, put(SETTINGS, channel)).andExpect(status().isNoContent());
            assertThat(db.queryForObject("SELECT notify_since FROM follow WHERE member_id = ? AND channel_id = ?",
                    LocalDateTime.class, viewer, channel)).isEqualTo(now.minusHours(1));
            request(viewer, delete(SETTINGS, channel)).andExpect(status().isNoContent());
            request(viewer, delete(SETTINGS, channel)).andExpect(status().isNoContent());
            statusOf(viewer, true, false);
        }

        @Test
        @DisplayName("should return both flags false when the member does not follow")
        void absent() throws Exception {
            statusOf(viewer, false, false);
        }

        @Test
        @DisplayName("should reject both notification settings when unauthenticated")
        void anonymous() throws Exception {
            for (var req : List.of(put(SETTINGS, channel), delete(SETTINGS, channel))) {
                mvc.perform(req.header("Origin", ORIGIN)).andExpect(status().isUnauthorized())
                        .andExpect(jsonPath("$.code").value("UNAUTHENTICATED"));
            }
        }

        @Test
        @DisplayName("should reject both changes with NOT_FOLLOWING when the channel is not followed")
        void notFollowing() throws Exception {
            reject(viewer, channel, 409, "NOT_FOLLOWING");
        }

        @Test
        @DisplayName("should reject both changes with CANNOT_FOLLOW_OWN_CHANNEL when the member owns the channel")
        void own() throws Exception {
            reject(owner, channel, 400, "CANNOT_FOLLOW_OWN_CHANNEL");
        }

        @Test
        @DisplayName("should reject both changes with CHANNEL_NOT_FOUND when the channel is missing")
        void missing() throws Exception {
            reject(viewer, Long.MAX_VALUE, 404, "CHANNEL_NOT_FOUND");
        }

    }

    @Nested
    class Purge {
        private long bulk(int count, LocalDateTime createdAt) {
            long id = notice(createdAt);
            db.update("""
                    INSERT INTO notification(member_id, broadcast_id)
                    SELECT id, ? FROM member WHERE ROWNUM <= ?
                    """, id, count);
            assertThat(recipients(id)).hasSize(count);
            return id;
        }

        @BeforeEach
        void members() {
            String prefix = "p" + UniqueSuffix.next();
            db.update("""
                    INSERT INTO member(email, password_hash, nickname, role)
                    SELECT ? || level || '@example.com', 'x', ? || level, 'MEMBER'
                    FROM dual CONNECT BY level <= 1001
                    """, prefix, prefix);
            redis.delete("notification:purge:lock");
        }

        @Test
        @DisplayName("should purge all 1001 expired deliveries and their notice only once when two purgers compete with 29 day data present")
        void compete() throws Exception {
            long old = bulk(1001, now.minusDays(31));
            long recent = notice(now.minusDays(29));
            deliver(viewer, recent);
            var both = frozen();
            together(() -> new NotificationPurger(both, redis).run());
            assertThat(recipients(old)).isEmpty();
            assertThat(notices(old)).isZero();
            assertThat(recipients(recent)).containsExactly(viewer);
            assertThat(notices(recent)).isOne();
            verify(both, times(1)).databaseNow();
            verify(both, times(2)).deleteExpiredBatch(old);
        }

        @Test
        @DisplayName("should retain notices one second short of 30 days and remove exactly 30 day notices when purging 1000 deliveries")
        void expiry() throws Exception {
            long old = bulk(1000, now.minusDays(30));
            long young = notice(now.minusDays(30).plusSeconds(1));
            deliver(viewer, young);
            new NotificationPurger(frozen(), redis).run();
            assertThat(recipients(old)).isEmpty();
            assertThat(notices(old)).isZero();
            assertThat(notices(young)).isOne();
            assertThat(recipients(young)).containsExactly(viewer);
        }
    }
}
