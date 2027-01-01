package com.livestream.community;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.AdditionalAnswers.delegatesTo;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.livestream.TestcontainersConfiguration;
import com.livestream.UniqueSuffix;
import com.livestream.chat.ChatRestrictionService;
import com.livestream.common.error.BusinessException;
import com.livestream.member.LoginMember;
import com.livestream.member.Role;
import java.nio.ByteBuffer;
import java.sql.Timestamp;
import java.sql.Types;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;
import java.util.stream.*;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.SqlParameterValue;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.transaction.support.TransactionTemplate;

@SpringBootTest
@AutoConfigureMockMvc
@Import(TestcontainersConfiguration.class)
class CommunityCommentIntegrationTest {
    @Autowired JdbcTemplate db;
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired CommunityCommentService service;
    @Autowired CommunityCommentMapper mapper;
    @Autowired CommunityPostService posts;
    @Autowired CommunityPostMapper postMapper;
    @Autowired ChatRestrictionService restrictions;
    @Autowired TransactionTemplate tx;

    private final Map<Long, Role> members = new LinkedHashMap<>();
    private long owner, rival, author, stranger, operator, channel, away, post, other, foreign;
    private static final String POST_GONE = "COMMUNITY_POST_NOT_FOUND";
    private static final String GONE = "COMMUNITY_COMMENT_NOT_FOUND";
    private static final String PARENT_DELETED = "COMMUNITY_COMMENT_PARENT_DELETED";
    private static final String CONFLICT = "COMMUNITY_COMMENT_CONFLICT";
    private static final String REUSED = "COMMUNITY_COMMENT_KEY_REUSED";
    private static final String LIMITED = "COMMUNITY_COMMENT_RATE_LIMITED";
    private static final String RESTRICTED = "CHANNEL_RESTRICTED";
    private static final String UNAVAILABLE = "SERVICE_UNAVAILABLE";
    private static final String DENIED = "이 채널에서 활동이 제한되었습니다";
    private static final Instant TICK = Instant.parse("2025-01-01T00:00:00.123456Z");

    @BeforeEach
    void setup() {
        owner = member(Role.STREAMER);
        rival = member(Role.STREAMER);
        author = member(Role.MEMBER);
        stranger = member(Role.MEMBER);
        operator = member(Role.OPERATOR);
        channel = channel(owner);
        away = channel(rival);
        post = newPost(channel);
        other = newPost(channel);
        foreign = newPost(away);
        db.update("INSERT INTO follow(member_id,channel_id) VALUES(?,?)", author, channel);
    }

    @AfterEach
    void clean() {
        tx.executeWithoutResult(status -> {
            String own = "SELECT id FROM community_post WHERE channel_id IN (" + channel + "," + away + ")";
            db.update("DELETE FROM chat_restriction WHERE channel_id=?", channel);
            db.update("DELETE FROM follow WHERE member_id=?", author);
            for (long member : members.keySet()) {
                db.update("DELETE FROM community_request WHERE member_id=?", member);
                db.update("DELETE FROM video_comment_request WHERE member_id=?", member);
                db.update("DELETE FROM video_comment WHERE member_id=?", member);
            }
            db.update("DELETE FROM community_comment WHERE parent_id IS NOT NULL AND post_id IN (" + own + ")");
            db.update("DELETE FROM community_comment WHERE post_id IN (" + own + ")");
            db.update("DELETE FROM community_post_like WHERE post_id IN (" + own + ")");
            db.update("DELETE FROM community_post WHERE channel_id IN (?,?)", channel, away);
            db.update("DELETE FROM video WHERE channel_id=?", channel);
            for (long member : members.keySet()) {
                db.update("DELETE FROM channel WHERE member_id=?", member);
                db.update("DELETE FROM member WHERE id=?", member);
            }
        });
    }

    private long number(String sql, Object... args) {
        return db.queryForObject(sql, Long.class, args);
    }

    private Instant time(String sql, Object... args) {
        var value = db.queryForObject(sql, OffsetDateTime.class, args);
        return value == null ? null : value.toInstant();
    }

    private long member(Role role) {
        String name = "댓글" + UniqueSuffix.next();
        db.update("INSERT INTO member(email,password_hash,nickname,role) VALUES(?,'x',?,?)", name + "@example.com", name, role.name());
        long id = number("SELECT id FROM member WHERE nickname=?", name);
        members.put(id, role);
        return id;
    }

    private long channel(long member) {
        db.update("INSERT INTO channel(member_id,name,title) VALUES(?,?,'제목')", member, "소식" + member);
        return number("SELECT id FROM channel WHERE member_id=?", member);
    }

    private long newPost(long target) {
        db.update("INSERT INTO community_post(channel_id,body) VALUES(?,'글')", target);
        return number("SELECT MAX(id) FROM community_post WHERE channel_id=?", target);
    }

    private String nickname(long id) {
        return db.queryForObject("SELECT nickname FROM member WHERE id=?", String.class, id);
    }

    private static String key() { return UUID.randomUUID().toString(); }
    private static PostActor streamer(long id) { return new PostActor(id, Role.STREAMER); }
    private static String path(long target) { return "/api/posts/" + target + "/comments"; }
    private static String item(long target, long id) { return path(target) + "/" + id; }
    private static CreateComment input(Long parent) { return new CreateComment("원문", parent, key()); }

    private long write(long member, long target, Long parent) {
        return service.create(target, member, input(parent)).id();
    }

    // 횟수 기록 없이 댓글 행과 저장한 수만 준비한다
    private List<Long> seed(long target, Long parent, long member, int count) {
        var ids = new ArrayList<Long>();
        for (int i = 0; i < count; i++) {
            long id = number("SELECT community_comment_seq.NEXTVAL FROM dual");
            db.update("INSERT INTO community_comment(id,post_id,parent_id,member_id,body,created_at) VALUES(?,?,?,?,'원문',?)",
                    id, target, new SqlParameterValue(Types.NUMERIC, parent), member, TICK.atOffset(ZoneOffset.UTC));
            ids.add(id);
        }
        db.update("UPDATE community_post SET comment_count=comment_count+? WHERE id=?", count, target);
        return ids;
    }

    private long seed(long target, Long parent, long member) { return seed(target, parent, member, 1).getFirst(); }

    private void at(long id, String instant) {
        db.update("UPDATE community_comment SET created_at=? WHERE id=?", Instant.parse(instant).atOffset(ZoneOffset.UTC), id);
    }

    private void remove(long id) {
        db.update("UPDATE community_comment SET deleted_at=SYSTIMESTAMP WHERE id=?", id);
        db.update("UPDATE community_post SET comment_count=comment_count-1 WHERE id=(SELECT post_id FROM community_comment WHERE id=?)", id);
    }

    private long rows(long target) { return number("SELECT COUNT(*) FROM community_comment WHERE post_id=?", target); }
    private long alive(long target) {
        return number("SELECT COUNT(*) FROM community_comment WHERE post_id=? AND deleted_at IS NULL", target);
    }
    private long stored(long target) { return number("SELECT comment_count FROM community_post WHERE id=?", target); }
    private long successes(long member) {
        return number("SELECT COUNT(success_at) FROM community_request WHERE member_id=? AND kind='COMMENT'", member);
    }
    private long requests(long member) { return number("SELECT COUNT(*) FROM community_request WHERE member_id=?", member); }
    private boolean deleted(long id) {
        return number("SELECT COUNT(deleted_at) FROM community_comment WHERE id=?", id) == 1;
    }
    private String text(long id) {
        return db.queryForObject("SELECT body FROM community_comment WHERE id=?", String.class, id);
    }

    private void age(long member) {
        db.update("UPDATE community_request SET success_at=success_at-INTERVAL '1' DAY WHERE member_id=?", member);
    }

    private void fill(String table, String kind, long member, int count) {
        db.update("INSERT INTO " + table + "(member_id," + (kind == null ? "" : "kind,") + "success_at) SELECT ?,"
                + (kind == null ? "" : "'" + kind + "',") + "SYSTIMESTAMP FROM dual CONNECT BY LEVEL<=" + count, member);
    }

    private void restrict(String until) {
        lift();
        db.update("""
                INSERT INTO chat_restriction(channel_id,member_id,reason,restricted_at,expires_at)
                VALUES(?,?,'비밀사유',SYS_EXTRACT_UTC(SYSTIMESTAMP),?)
                """, channel, author, until == null ? null : Timestamp.valueOf(until));
    }

    private void lift() { db.update("DELETE FROM chat_restriction WHERE channel_id=?", channel); }

    private MockHttpServletRequestBuilder submit(long target, CreateComment input) throws Exception {
        var request = post(path(target)).content(json.writeValueAsBytes(
                new CommunityCommentController.Post(input.body(), input.parentId())));
        return input.requestKey() == null ? request : request.header("Idempotency-Key", input.requestKey());
    }

    private MockHttpServletRequestBuilder change(long target, long id, String body, Long version) throws Exception {
        return patch(item(target, id)).content(json.writeValueAsBytes(new CommunityCommentController.Edit(body, version)));
    }

    private record Response(int status, JsonNode body, String cache) {
        JsonNode expect(int expected) {
            assertThat(status).as(String.valueOf(body)).isEqualTo(expected);
            return body;
        }
        String error(int status, String code) {
            assertThat(expect(status).path("code").asText()).isEqualTo(code);
            return body.path("message").asText();
        }
    }

    private Response send(long member, MockHttpServletRequestBuilder request) throws Exception {
        if (member != 0) {
            Role role = members.get(member);
            request.with(authentication(UsernamePasswordAuthenticationToken.authenticated(new LoginMember(member, role),
                    null, List.of(new SimpleGrantedAuthority("ROLE_" + role)))));
        }
        var result = mvc.perform(request.header("Origin", "http://localhost:8000").contentType("application/json"))
                .andReturn().getResponse();
        return new Response(result.getStatus(), json.readTree(result.getContentAsByteArray()), result.getHeader("Cache-Control"));
    }

    private JsonNode page(long member, long target, Long parent, String cursor) throws Exception {
        var request = get(path(target));
        if (parent != null) request.param("parentId", parent.toString());
        if (cursor != null) request.param("cursor", cursor);
        return send(member, request).expect(200);
    }

    private static List<Long> ids(JsonNode page) {
        return StreamSupport.stream(page.required("items").spliterator(), false)
                .map(row -> row.required("id").longValue()).toList();
    }

    private static String next(JsonNode page) { return page.required("nextCursor").textValue(); }

    // 상세, 채널 목록, 최근 소식이 알려 주는 댓글 수
    private List<Long> counts(long target) throws Exception {
        var result = new ArrayList<Long>();
        result.add(send(0, get("/api/posts/" + target)).expect(200).required("commentCount").longValue());
        for (String url : List.of("/api/channels/" + channel + "/posts", "/api/me/following/posts")) {
            for (var row : send(author, get(url)).expect(200).required("items")) {
                if (row.required("id").longValue() == target) result.add(row.required("commentCount").longValue());
            }
        }
        return result;
    }

    @FunctionalInterface
    interface Work { void run() throws Exception; }

    private static String code(Work work) throws Exception {
        try {
            work.run();
            return "OK";
        } catch (BusinessException denied) {
            return denied.getCode().name();
        }
    }

    private CommunityCommentService app(CommunityCommentMapper queries, CommunityPostMapper shared, ChatRestrictionService chat) {
        return new CommunityCommentService(queries, shared, chat, tx);
    }

    private CommunityCommentService second() { return app(mapper, postMapper, restrictions); }

    private CommunityPostMapper clock(Instant now) {
        var shared = mock(CommunityPostMapper.class, delegatesTo(postMapper));
        doReturn(now).when(shared).now();
        return shared;
    }

    private CommunityCommentService fixed(Instant now) { return app(mapper, clock(now), restrictions); }

    private List<String> race(List<Work> works) throws Exception {
        var gate = new CyclicBarrier(works.size());
        try (var pool = Executors.newFixedThreadPool(works.size())) {
            var futures = works.stream().map(work -> pool.submit(() -> {
                gate.await(10, TimeUnit.SECONDS);
                return code(work);
            })).toList();
            var results = new ArrayList<String>();
            for (var future : futures) results.add(future.get(30, TimeUnit.SECONDS));
            return results;
        }
    }

    // 먼저 잠근 쪽이 커밋할 때까지 뒤 요청이 기다리는지 확인하고 뒤 요청의 결과를 준다
    private String overlap(Work first, Work next) throws Exception {
        try (var pool = Executors.newSingleThreadExecutor()) {
            var waiting = new AtomicReference<Future<String>>();
            tx.executeWithoutResult(status -> {
                try {
                    first.run();
                } catch (Exception e) {
                    throw new IllegalStateException(e);
                }
                waiting.set(pool.submit(() -> code(next)));
                assertThatThrownBy(() -> waiting.get().get(500, TimeUnit.MILLISECONDS)).isInstanceOf(TimeoutException.class);
            });
            return waiting.get().get(20, TimeUnit.SECONDS);
        }
    }

    // other에 남긴 성공이 60초가 되기 직전에 판정하는 동안 other를 삭제하고 판정 결과를 준다
    private String deleteOtherDuringLimit(Instant expiry, Consumer<CommunityCommentService> change) throws Exception {
        var remover = new CommunityPostService(clock(expiry), restrictions, tx);
        try (var pool = Executors.newSingleThreadExecutor()) {
            var competing = new AtomicReference<Future<?>>();
            var shared = mock(CommunityPostMapper.class, delegatesTo(postMapper));
            doAnswer(call -> {
                competing.set(pool.submit(() -> remover.delete(streamer(owner), other)));
                try {
                    competing.get().get(500, TimeUnit.MILLISECONDS);
                } catch (TimeoutException waitingForCommit) {
                    // 판정에 쓰는 기록이 잠겨 있으면 판정이 끝난 뒤에 삭제된다.
                }
                return expiry.minusNanos(1000);
            }).when(shared).now();
            String result = code(() -> change.accept(app(mapper, shared, restrictions)));
            competing.get().get(10, TimeUnit.SECONDS);
            return result;
        }
    }

    private static final String FOUR_THOUSAND = "a" + "\u0301".repeat(1999) + "b";

    @Nested
    class ListTests {
        @Test
        @DisplayName("should return twenty then one roots newest first and replies oldest first by time and id when a guest pages twenty one tied roots and replies")
        void order() throws Exception {
            var roots = seed(post, null, author, 21);
            long parent = roots.getFirst();
            var replies = seed(post, parent, stranger, 21);
            at(parent, "2025-01-01T00:00:01Z");
            at(replies.getLast(), "2024-12-31T00:00:00Z");
            var newest = new ArrayList<>(List.of(parent));
            newest.addAll(roots.subList(1, 21).reversed());
            var oldest = new ArrayList<>(List.of(replies.getLast()));
            oldest.addAll(replies.subList(0, 20));

            for (Long scope : Arrays.asList(null, parent)) {
                var expected = scope == null ? newest : oldest;
                var first = page(0, post, scope, null);
                assertThat(ids(first)).isEqualTo(expected.subList(0, 20));
                var last = page(0, post, scope, next(first));
                assertThat(ids(last)).containsExactly(expected.getLast());
                assertThat(next(last)).isNull();
            }
        }

        @Test
        @DisplayName("should neither skip nor repeat comments when the cursor row is deleted and a newer comment is added between pages")
        void moving() throws Exception {
            var roots = seed(post, null, author, 21);
            long parent = roots.getLast();
            var replies = seed(post, parent, stranger, 21);
            var firstRoots = page(0, post, null, null);
            var firstReplies = page(0, post, parent, null);
            remove(roots.get(1));
            remove(replies.get(19));
            at(seed(post, null, author), "2099-01-01T00:00:00Z");
            long added = seed(post, parent, stranger);
            at(added, "2099-01-01T00:00:00Z");

            assertThat(ids(firstRoots)).hasSize(20).endsWith(roots.get(1));
            assertThat(ids(page(0, post, null, next(firstRoots)))).containsExactly(roots.getFirst());
            assertThat(ids(firstReplies)).hasSize(20).endsWith(replies.get(19));
            assertThat(ids(page(0, post, parent, next(firstReplies)))).containsExactly(replies.get(20), added);
        }

        @Test
        @DisplayName("should return a null cursor when exactly twenty visible roots or replies remain among deleted rows")
        void twenty() throws Exception {
            var roots = seed(post, null, author, 22);
            long parent = roots.get(10);
            var replies = seed(post, parent, stranger, 22);
            for (var rows : List.of(roots, replies)) {
                remove(rows.getFirst());
                remove(rows.getLast());
            }
            for (Long scope : Arrays.asList(null, parent)) {
                var page = page(0, post, scope, null);
                assertThat(ids(page)).hasSize(20);
                assertThat(next(page)).isNull();
            }
        }

        @Test
        @DisplayName("should return 400 when the cursor is malformed or belongs to another post parent post list or video")
        void cursor() throws Exception {
            long parent = seed(post, null, author, 21).getFirst();
            long another = seed(post, null, author);
            seed(post, parent, stranger, 21);
            seed(other, null, author, 21);
            String root = next(page(0, post, null, null));
            String reply = next(page(0, post, parent, null));
            String elsewhere = next(page(0, other, null, null));
            String video = Base64.getUrlEncoder().withoutPadding().encodeToString(ByteBuffer.allocate(36)
                    .putLong(post).putLong(0).putLong(TICK.getEpochSecond()).putInt(TICK.getNano()).putLong(parent).array());
            for (String wrong : List.of("", "###", root + "0/", reply, elsewhere, video,
                    new PostCursor(TICK, parent).encode(channel))) {
                send(0, get(path(post)).param("cursor", wrong)).error(400, "INVALID_INPUT");
            }
            for (String wrong : List.of(root, reply)) {
                send(0, get(path(post)).param("parentId", "" + another).param("cursor", wrong)).error(400, "INVALID_INPUT");
            }
        }

        @Test
        @DisplayName("should expose no body or nickname in lists and return 404 on single reads when comments are deleted")
        void hidden() throws Exception {
            long root = write(author, post, null);
            long reply = write(author, post, root);
            long childless = write(author, post, null);
            assertThat(send(0, get(item(post, root))).expect(200).path("body").asText()).isEqualTo("원문");
            service.delete(post, author, childless);
            service.delete(post, author, root);

            for (long viewer : List.of(0L, author, owner)) {
                var roots = page(viewer, post, null, null);
                assertThat(roots.required("items")).hasSize(1);
                assertThat(roots.at("/items/0")).isEqualTo(json.readTree(
                        "{\"id\":" + root + ",\"deleted\":true,\"hasReplies\":true}"));
                assertThat(ids(page(viewer, post, root, null))).containsExactly(reply);
                for (long id : List.of(root, childless)) {
                    var single = send(viewer, get(item(post, id)));
                    single.error(404, GONE);
                    assertThat(single.body().toString()).doesNotContain("원문", nickname(author));
                }
            }
            service.delete(post, author, reply);
            for (Long scope : Arrays.asList(null, root)) assertThat(ids(page(author, post, scope, null))).isEmpty();
            send(author, get(item(post, reply))).error(404, GONE);
        }

        @Test
        @DisplayName("should keep reading and permitted deletion but return 503 on create and edit when only the restriction lookup fails")
        void lookupFailure() throws Exception {
            long id = write(author, post, null);
            var broken = app(mapper, postMapper, mock(ChatRestrictionService.class, call -> {
                throw new DataAccessResourceFailureException("restriction");
            }));
            var page = broken.list(post, author, new CommentQuery(null, null));
            assertThat(page.canWrite()).isFalse();
            assertThat(page.restrictionMessage()).isEqualTo("잠시 후 다시 시도해 주세요");
            assertThat(page.items()).singleElement().isInstanceOfSatisfying(VisibleComment.class, row -> {
                assertThat(row.body()).isEqualTo("원문");
                assertThat(row.canEdit()).isFalse();
                assertThat(row.canDelete()).isTrue();
            });
            assertThat(code(() -> broken.create(post, author, input(null)))).isEqualTo(UNAVAILABLE);
            assertThat(code(() -> broken.edit(post, author, new EditComment(id, "변경", 1)))).isEqualTo(UNAVAILABLE);
            assertThat(rows(post)).isOne();
            assertThat(requests(author)).isOne();
            assertThat(text(id)).isEqualTo("원문");
            broken.delete(post, author, id);
            assertThat(deleted(id)).isTrue();
        }
    }

    @Nested
    class CreateTests {
        @Test
        @DisplayName("should return 201 with only an id and read the current nickname and creation time when a member posts a root and a reply then renames")
        void created() throws Exception {
            Instant before = postMapper.now();
            var first = send(author, submit(post, input(null))).expect(201);
            long root = first.required("id").longValue();
            var second = send(author, submit(post, input(root))).expect(201);
            long reply = second.required("id").longValue();
            Instant after = postMapper.now();
            assertThat(first).hasSize(1);
            assertThat(second).hasSize(1);
            String renamed = "새" + UniqueSuffix.next();
            db.update("UPDATE member SET nickname=? WHERE id=?", renamed, author);
            for (var row : List.of(page(0, post, null, null).at("/items/0"), page(0, post, root, null).at("/items/0"))) {
                assertThat(row.required("nickname").asText()).isEqualTo(renamed);
                assertThat(Instant.parse(row.required("createdAt").asText())).isBetween(before, after);
                assertThat(row.required("editedAt").isNull()).isTrue();
            }
            assertThat(ids(page(0, post, root, null))).containsExactly(reply);
        }

        @Test
        @DisplayName("should trim edges and keep inner line breaks as LF when posts and edits contain CRLF and CR")
        void normalize() throws Exception {
            String raw = " \u3000첫째\r\n둘째\r셋째 \n";
            long id = send(author, submit(post, new CreateComment(raw, null, key()))).expect(201).required("id").longValue();
            assertThat(text(id)).isEqualTo("첫째\n둘째\n셋째");
            send(author, change(post, id, "중간", 1L)).expect(204);
            send(author, change(post, id, raw, 2L)).expect(204);
            assertThat(text(id)).isEqualTo("첫째\n둘째\n셋째");
        }

        @Test
        @DisplayName("should raise the same comment count by one in the post list detail and news when each root or reply is registered")
        void counted() throws Exception {
            assertThat(counts(post)).containsExactly(0L, 0L, 0L);
            long root = write(author, post, null);
            assertThat(counts(post)).containsExactly(1L, 1L, 1L);
            write(stranger, post, root);
            assertThat(counts(post)).containsExactly(2L, 2L, 2L);
            assertThat(counts(other)).containsExactly(0L, 0L, 0L);
        }

        @Test
        @DisplayName("should create separate comments when a member uses a fresh key or another member uses the same key")
        void separate() {
            var input = input(null);
            long first = service.create(post, author, input).id();
            long fresh = write(author, post, null);
            long theirs = service.create(post, stranger, input).id();
            assertThat(Set.of(first, fresh, theirs)).hasSize(3);
            assertThat(stored(post)).isEqualTo(3);
        }

        @Test
        @DisplayName("should accept new posts and edits when the restriction is lifted or expired or applies to another channel")
        void released() throws Exception {
            restrict(null);
            long elsewhere = send(author, submit(foreign, input(null))).expect(201).required("id").longValue();
            send(author, change(foreign, elsewhere, "변경", 1L)).expect(204);
            send(author, submit(post, input(null))).error(403, RESTRICTED);
            lift();
            long id = send(author, submit(post, input(null))).expect(201).required("id").longValue();
            restrict("2025-01-01 00:00:00");
            send(author, change(post, id, "변경", 1L)).expect(204);
            send(author, submit(post, input(id))).expect(201);
        }

        @Test
        @DisplayName("should accept one and five hundred visible characters and four thousand bytes when creating and editing")
        void bounds() throws Exception {
            long target = write(author, post, null);
            long version = 1;
            for (String text : List.of("👩‍💻", "가".repeat(500), FOUR_THOUSAND)) {
                age(author);
                long id = send(author, submit(post, new CreateComment(text, null, key()))).expect(201).required("id").longValue();
                assertThat(text(id)).isEqualTo(text);
                send(author, change(post, target, text, version++)).expect(204);
                assertThat(text(target)).isEqualTo(text);
            }
        }

        @Test
        @DisplayName("should return the same 201 id with one row one success and one count when two apps concurrently submit one key for a root and for a reply")
        void duplicate() throws Exception {
            long parent = seed(post, null, stranger);
            var results = new ConcurrentLinkedQueue<Long>();
            for (Long scope : Arrays.asList(null, parent)) {
                var input = input(scope);
                long before = rows(post);
                results.clear();
                assertThat(race(List.of(
                        () -> results.add(send(author, submit(post, input)).expect(201).required("id").longValue()),
                        () -> results.add(second().create(post, author, input).id())))).containsOnly("OK");
                results.add(service.create(post, author, new CreateComment("  원문\n", scope, input.requestKey())).id());
                assertThat(results).hasSize(3);
                assertThat(new HashSet<>(results)).hasSize(1);
                assertThat(rows(post)).isEqualTo(before + 1);
                assertThat(stored(post)).isEqualTo(before + 1);
            }
            assertThat(successes(author)).isEqualTo(2);
        }

        @Test
        @DisplayName("should return only the original id without restoring the row or count when a deleted comment registration is retried")
        void deletedRetry() throws Exception {
            var input = input(null);
            long id = service.create(post, author, input).id();
            service.delete(post, owner, id);
            var retried = send(author, submit(post, input)).expect(201);
            assertThat(retried).hasSize(1);
            assertThat(retried.required("id").longValue()).isEqualTo(id);
            assertThat(deleted(id)).isTrue();
            assertThat(rows(post)).isOne();
            assertThat(stored(post)).isZero();
            assertThat(successes(author)).isOne();
        }

        @Test
        @DisplayName("should return 404 even for changed text when the target post was deleted before the retry")
        void missingPost() throws Exception {
            var input = input(null);
            service.create(post, author, input);
            posts.delete(streamer(owner), post);
            for (String text : List.of("원문", "바뀐 글")) {
                send(author, submit(post, new CreateComment(text, null, input.requestKey()))).error(404, POST_GONE);
            }
            assertThat(rows(post)).isZero();
        }

        @Test
        @DisplayName("should allow five successes and return one 429 when two apps race six roots replies and edits by one member across posts")
        void limit() throws Exception {
            long parent = seed(post, null, stranger);
            long far = seed(other, null, stranger);
            long mine = seed(post, null, author);
            long yours = seed(other, null, author);
            var app = second();
            assertThat(race(List.of(
                    () -> service.create(post, author, input(null)), () -> app.create(other, author, input(null)),
                    () -> service.create(post, author, input(parent)), () -> app.create(other, author, input(far)),
                    () -> service.edit(post, author, new EditComment(mine, "변경", 1)),
                    () -> app.edit(other, author, new EditComment(yours, "변경", 1)))))
                    .containsExactlyInAnyOrder("OK", "OK", "OK", "OK", "OK", LIMITED);
            assertThat(successes(author)).isEqualTo(5);
            for (long target : List.of(post, other)) assertThat(stored(target)).isEqualTo(alive(target));
        }

        private void window(boolean expired) throws Exception {
            for (int i = 0; i < 5; i++) service.delete(post, author, write(author, post, null));
            Instant first = time("SELECT MIN(success_at) FROM community_request WHERE member_id=?", author);
            var app = fixed(first.plusSeconds(60).minusNanos(expired ? 0 : 1000));
            assertThat(code(() -> app.create(post, author, input(null)))).isEqualTo(expired ? "OK" : LIMITED);
            assertThat(alive(post)).isEqualTo(expired ? 1 : 0);
        }

        @Test
        @DisplayName("should reject a sixth change when the oldest success is just under sixty seconds old even though its comment was deleted")
        void withinMinute() throws Exception { window(false); }

        @Test
        @DisplayName("should allow the next change when the oldest success is exactly sixty seconds old")
        void afterMinute() throws Exception { window(true); }

        @Test
        @DisplayName("should count comments apart from community posts and video comments when each reaches its own limit")
        void independent() throws Exception {
            fill("community_request", "POST", owner, 5);
            fill("video_comment_request", null, owner, 5);
            long root = write(owner, post, null);
            for (int i = 0; i < 4; i++) write(owner, post, root);
            assertThat(code(() -> write(owner, post, null))).isEqualTo(LIMITED);

            db.update("DELETE FROM community_request WHERE member_id=? AND kind='POST'", owner);
            db.update("DELETE FROM video_comment_request WHERE member_id=?", owner);
            String name = key();
            db.update("""
                    INSERT INTO video(channel_id,kind,status,is_public,title,object_name,duration_seconds,size_bytes)
                    VALUES(?,'UPLOAD','READY',1,'영상',?,90,200)
                    """, channel, name);
            long video = number("SELECT id FROM video WHERE object_name=?", name);
            assertThat(posts.create(streamer(owner), new CreatePost("새 글", key())).id()).isPositive();
            send(owner, post("/api/videos/" + video + "/comments").header("Idempotency-Key", key())
                    .content("{\"body\":\"영상 댓글\"}")).expect(201);
        }

        @Test
        @DisplayName("should still reject the sixth change when another post holding an earlier success is deleted while the limit is being judged")
        void deletionDuringLimit() throws Exception {
            write(author, other, null);
            Instant expiry = time("SELECT success_at FROM community_request WHERE member_id=?", author).plusSeconds(60);
            for (int i = 0; i < 4; i++) write(author, post, null);
            assertThat(deleteOtherDuringLimit(expiry, app -> app.create(post, author, input(null)))).isEqualTo(LIMITED);
            assertThat(rows(post)).isEqualTo(4);
            assertThat(rows(other)).isZero();
        }

        private void denials(boolean expired) throws Exception {
            long misplaced = seed(other, null, stranger);
            long removed = seed(post, null, stranger);
            remove(removed);
            var inputs = new LinkedHashMap<String, CreateComment>();
            inputs.put(GONE, input(misplaced));
            inputs.put(PARENT_DELETED, input(removed));
            inputs.put(RESTRICTED, input(null));
            inputs.put(LIMITED, input(null));
            for (var denial : inputs.entrySet()) {
                if (denial.getKey().equals(RESTRICTED)) restrict(null);
                else lift();
                if (denial.getKey().equals(LIMITED)) fill("community_request", "COMMENT", author, 5);
                assertThat(code(() -> service.create(post, author, denial.getValue()))).isEqualTo(denial.getKey());
            }
            // 거절 사유를 모두 없애 다시 판정하면 성공하는 상태로 만든다
            age(author);
            db.update("UPDATE community_comment SET post_id=? WHERE id=?", post, misplaced);
            db.update("UPDATE community_comment SET deleted_at=NULL WHERE id=?", removed);
            long before = rows(post);
            long counted = successes(author);
            for (var denial : inputs.entrySet()) {
                Instant at = time("SELECT processed_at FROM community_request WHERE member_id=? AND request_key=?",
                        author, denial.getValue().requestKey());
                var app = fixed(at.plusSeconds(86400).minusNanos(expired ? 0 : 1000));
                assertThat(code(() -> app.create(post, author, denial.getValue()))).isEqualTo(expired ? "OK" : denial.getKey());
            }
            assertThat(rows(post)).isEqualTo(before + (expired ? 4 : 0));
            assertThat(successes(author)).isEqualTo(counted + (expired ? 4 : 0));
        }

        @Test
        @DisplayName("should replay the original 404 409 403 and 429 without counting when each denial is just under twenty four hours old")
        void replayDenial() throws Exception { denials(false); }

        @Test
        @DisplayName("should judge the same key anew before cleanup when the denial reaches twenty four hours")
        void expiredDenial() throws Exception { denials(true); }

        @Test
        @DisplayName("should return 409 without a row success or count when root deletion commits before a waiting reply")
        void rootFirst() throws Exception {
            long root = seed(post, null, stranger);
            assertThat(overlap(() -> service.delete(post, stranger, root),
                    () -> second().create(post, author, input(root)))).isEqualTo(PARENT_DELETED);
            assertThat(rows(post)).isOne();
            assertThat(stored(post)).isZero();
            assertThat(successes(author)).isZero();
        }

        @Test
        @DisplayName("should finish the change that already passed the restriction check and reject the next one when a restriction starts in between")
        void passedCheck() throws Exception {
            var chat = spy(restrictions);
            doAnswer(call -> {
                var checked = call.callRealMethod();
                CompletableFuture.runAsync(() -> restrict(null)).get(10, TimeUnit.SECONDS);
                return checked;
            }).when(chat).findActive(channel, author);
            long id = app(mapper, postMapper, chat).create(post, author, input(null)).id();
            assertThat(alive(post)).isOne();
            assertThat(code(() -> service.create(post, author, input(null)))).isEqualTo(RESTRICTED);
            assertThat(code(() -> service.edit(post, author, new EditComment(id, "변경", 1)))).isEqualTo(RESTRICTED);
            assertThat(stored(post)).isOne();
        }

        @Test
        @DisplayName("should return 400 with a reason and no writes when created or edited text is missing blank five hundred one characters or four thousand one bytes")
        void invalidText() throws Exception {
            long id = write(author, post, null);
            var reasons = new LinkedHashMap<String, String>();
            reasons.put(null, "본문을 입력해 주세요");
            reasons.put(" \n\u00a0\u3000", "본문을 입력해 주세요");
            reasons.put("가".repeat(501), "500자까지 입력할 수 있습니다");
            reasons.put(FOUR_THOUSAND + "c", "4,000바이트까지 입력할 수 있습니다");
            for (var invalid : reasons.entrySet()) {
                var input = new CreateComment(invalid.getKey(), null, key());
                assertThat(send(author, submit(post, input)).error(400, "INVALID_INPUT")).isEqualTo(invalid.getValue());
                assertThat(send(author, change(post, id, invalid.getKey(), 1L)).error(400, "INVALID_INPUT")).isEqualTo(invalid.getValue());
            }
            assertThat(rows(post)).isOne();
            assertThat(requests(author)).isOne();
            assertThat(text(id)).isEqualTo("원문");
        }

        @Test
        @DisplayName("should reject without storing or counting a change when created or edited text has only invisible characters")
        void invisibleText() throws Exception {
            long id = write(author, post, null);
            for (String invisible : List.of("\u200b", "\u3164", "\u200b \u3164\n\ufe0f")) {
                var input = new CreateComment(invisible, null, key());
                assertThat(send(author, submit(post, input)).error(400, "INVALID_INPUT")).isEqualTo("본문을 입력해 주세요");
                assertThat(send(author, change(post, id, invisible, 1L)).error(400, "INVALID_INPUT")).isEqualTo("본문을 입력해 주세요");
            }
            assertThat(rows(post)).isOne();
            assertThat(stored(post)).isOne();
            assertThat(requests(author)).isOne();
            assertThat(successes(author)).isOne();
            assertThat(text(id)).isEqualTo("원문");
        }

        @Test
        @DisplayName("should store the text unchanged when invisible characters accompany visible ones on create and edit")
        void invisibleCharactersInVisibleText() throws Exception {
            String body = "\u200b👨\u200D👩\u200D👧\u200D👦\u3164";
            long id = send(author, submit(post, new CreateComment(body, null, key()))).expect(201).required("id").longValue();
            assertThat(text(id)).isEqualTo(body);
            long edited = write(author, post, null);
            send(author, change(post, edited, body, 1L)).expect(204);
            assertThat(text(edited)).isEqualTo(body);
        }

        @Test
        @DisplayName("should return 400 without recording a request when the key is missing or malformed")
        void invalidKey() throws Exception {
            for (String wrong : Arrays.asList(null, "", "1-1-1-1-1", key() + "0", key().replace('-', '0'))) {
                send(author, submit(post, new CreateComment("원문", null, wrong))).error(400, "INVALID_INPUT");
            }
            assertThat(requests(author)).isZero();
            assertThat(rows(post)).isZero();
        }

        @Test
        @DisplayName("should return 422 without another write when the key is reused with a different body parent or existing post")
        void reused() throws Exception {
            long parent = seed(post, null, stranger);
            var input = input(null);
            long id = service.create(post, author, input).id();
            send(author, submit(post, new CreateComment("다른 글", null, input.requestKey()))).error(422, REUSED);
            send(author, submit(post, new CreateComment("원문", parent, input.requestKey()))).error(422, REUSED);
            send(author, submit(other, input)).error(422, REUSED);
            assertThat(rows(post)).isEqualTo(2);
            assertThat(rows(other)).isZero();
            assertThat(successes(author)).isOne();
            assertThat(service.create(post, author, input).id()).isEqualTo(id);
        }

        @Test
        @DisplayName("should return 404 without a row success or count when the parent belongs to another post or is a reply")
        void wrongParent() throws Exception {
            long root = seed(post, null, stranger);
            long reply = seed(post, root, stranger);
            long elsewhere = seed(other, null, stranger);
            for (long parent : List.of(reply, elsewhere)) {
                send(author, submit(post, input(parent))).error(404, GONE);
            }
            assertThat(rows(post)).isEqualTo(2);
            assertThat(stored(post)).isEqualTo(2);
            assertThat(successes(author)).isZero();
        }

        @Test
        @DisplayName("should return 403 with the timed or permanent notice but no reason on create and edit and still allow reading and own deletion when restricted")
        void restricted() throws Exception {
            for (String until : Arrays.asList("2099-03-04 05:06:00", null)) {
                String notice = until == null ? DENIED : "3월 4일 14:06까지 " + DENIED;
                lift();
                long id = write(author, post, null);
                restrict(until);
                for (var request : List.of(submit(post, input(null)), change(post, id, "변경", 1L))) {
                    var response = send(author, request);
                    assertThat(response.error(403, RESTRICTED)).isEqualTo(notice);
                    assertThat(response.body().toString()).doesNotContain("비밀사유");
                }
                var page = page(author, post, null, null);
                assertThat(page.required("restrictionMessage").asText()).isEqualTo(notice);
                assertThat(page.required("canWrite").asBoolean()).isFalse();
                assertThat(page.at("/items/0/body").asText()).isEqualTo("원문");
                assertThat(page.at("/items/0/canEdit").asBoolean()).isFalse();
                assertThat(page.at("/items/0/canDelete").asBoolean()).isTrue();
                send(author, delete(item(post, id))).expect(204);
                assertThat(stored(post)).isZero();
            }
        }

        @Test
        @DisplayName("should roll back the row request and count together when the count update fails on create or delete")
        void rollback() throws Exception {
            long id = seed(post, null, author);
            var queries = mock(CommunityCommentMapper.class, delegatesTo(mapper));
            doReturn(0).when(queries).countComment(eq(post), anyInt());
            var broken = app(queries, postMapper, restrictions);
            assertThat(code(() -> broken.create(post, author, input(null)))).isEqualTo(UNAVAILABLE);
            assertThat(code(() -> broken.delete(post, author, id))).isEqualTo(UNAVAILABLE);
            assertThat(rows(post)).isOne();
            assertThat(requests(author)).isZero();
            assertThat(deleted(id)).isFalse();
            assertThat(stored(post)).isOne();
        }

        private List<String> blocked(String lock, long id, List<Work> works) {
            return tx.execute(status -> {
                number(lock + " FOR UPDATE", id);
                try {
                    return race(works);
                } catch (Exception e) {
                    throw new IllegalStateException(e);
                }
            });
        }

        @Test
        @DisplayName("should return 503 without partial changes when the member or post lock times out on create edit or delete")
        void timeout() {
            long mine = seed(post, null, author);
            long theirs = seed(post, null, stranger);
            assertThat(blocked("SELECT id FROM member WHERE id=?", author, List.of(
                    () -> service.create(post, author, input(null)),
                    () -> service.edit(post, author, new EditComment(mine, "변경", 1))))).containsOnly(UNAVAILABLE);
            assertThat(blocked("SELECT id FROM community_post WHERE id=?", post, List.of(
                    () -> service.create(post, author, input(null)),
                    () -> service.edit(post, stranger, new EditComment(theirs, "변경", 1)),
                    () -> service.delete(post, owner, mine)))).containsOnly(UNAVAILABLE);
            assertThat(rows(post)).isEqualTo(2);
            assertThat(alive(post)).isEqualTo(2);
            assertThat(stored(post)).isEqualTo(2);
            assertThat(requests(author) + requests(stranger)).isZero();
            assertThat(List.of(text(mine), text(theirs))).containsOnly("원문");
        }
    }

    @Nested
    class EditTests {
        @Test
        @DisplayName("should return one 204 and one 409 while keeping order and count when two windows save the same version")
        void conflict() throws Exception {
            long older = seed(post, null, author);
            long newer = seed(post, null, stranger);
            var statuses = new ConcurrentLinkedQueue<Integer>();
            race(List.of(() -> statuses.add(send(author, change(post, older, "첫 창", 1L)).status()),
                    () -> statuses.add(send(author, change(post, older, "둘째 창", 1L)).status())));
            assertThat(statuses).containsExactlyInAnyOrder(204, 409);
            assertThat(code(() -> second().edit(post, author, new EditComment(older, "늦은 글", 1)))).isEqualTo(CONFLICT);
            assertThat(text(older)).isIn("첫 창", "둘째 창");
            var page = page(0, post, null, null);
            assertThat(ids(page)).containsExactly(newer, older);
            assertThat(page.at("/items/1/version").longValue()).isEqualTo(2);
            assertThat(page.at("/items/1/editedAt").isNull()).isFalse();
            assertThat(counts(post)).containsExactly(2L, 2L, 2L);
        }

        @Test
        @DisplayName("should never revive or disclose a comment when an edit races its deletion in either order")
        void deletion() throws Exception {
            long first = seed(post, null, author);
            long second = seed(post, null, author);
            assertThat(overlap(() -> service.delete(post, owner, first),
                    () -> second().edit(post, author, new EditComment(first, "변경", 1)))).isEqualTo(GONE);
            assertThat(overlap(() -> service.edit(post, author, new EditComment(second, "변경", 1)),
                    () -> second().delete(post, owner, second))).isEqualTo("OK");
            assertThat(deleted(first) && deleted(second)).isTrue();
            assertThat(ids(page(author, post, null, null))).isEmpty();
            assertThat(stored(post)).isZero();
            assertThat(text(first)).isEqualTo("원문");
        }

        @Test
        @DisplayName("should return 404 before 403 before 409 before 429 when several edit checks fail")
        void precedence() throws Exception {
            long mine = seed(post, null, author);
            long theirs = seed(post, null, stranger);
            fill("community_request", "COMMENT", author, 5);
            restrict(null);
            send(author, change(post, theirs, "변경", 9L)).error(404, GONE);
            send(author, change(post, mine, "변경", 9L)).error(403, RESTRICTED);
            lift();
            send(author, change(post, mine, "변경", 9L)).error(409, CONFLICT);
            send(author, change(post, mine, "변경", 1L)).error(429, LIMITED);
            assertThat(text(mine)).isEqualTo("원문");
        }

        @Test
        @DisplayName("should still reject the sixth change when another post holding an earlier success is deleted while the edit limit is being judged")
        void deletionDuringLimit() throws Exception {
            write(author, other, null);
            Instant expiry = time("SELECT success_at FROM community_request WHERE member_id=?", author).plusSeconds(60);
            long mine = write(author, post, null);
            for (int i = 0; i < 3; i++) write(author, post, null);
            assertThat(deleteOtherDuringLimit(expiry, app -> app.edit(post, author, new EditComment(mine, "변경", 1))))
                    .isEqualTo(LIMITED);
            assertThat(text(mine)).isEqualTo("원문");
            assertThat(rows(other)).isZero();
        }

        @Test
        @DisplayName("should return 404 when the channel owner or another member edits a comment by someone else")
        void permission() throws Exception {
            long id = write(author, post, null);
            for (long member : List.of(owner, stranger, operator)) {
                send(member, change(post, id, "변경", 1L)).error(404, GONE);
                assertThat(page(member, post, null, null).at("/items/0/canEdit").asBoolean()).isFalse();
            }
            assertThat(page(author, post, null, null).at("/items/0/canEdit").asBoolean()).isTrue();
            assertThat(text(id)).isEqualTo("원문");
        }

        @Test
        @DisplayName("should return 400 without changes when the version is missing or zero")
        void version() throws Exception {
            long id = write(author, post, null);
            for (Long version : Arrays.asList(null, 0L)) {
                send(author, change(post, id, "변경", version)).error(400, "INVALID_INPUT");
            }
            assertThat(text(id)).isEqualTo("원문");
            assertThat(successes(author)).isOne();
        }
    }

    @Nested
    class DeleteTests {
        @Test
        @DisplayName("should return 204 and leave counts of one one and zero when a root is deleted twice then its last reply is deleted by the author or channel owner")
        void counts() throws Exception {
            for (boolean byOwner : List.of(false, true)) {
                long root = write(author, post, null);
                long reply = write(stranger, post, root);
                assertThat(CommunityCommentIntegrationTest.this.counts(post)).containsExactly(2L, 2L, 2L);
                for (int i = 0; i < 2; i++) {
                    send(byOwner ? owner : author, delete(item(post, root))).expect(204);
                    assertThat(CommunityCommentIntegrationTest.this.counts(post)).containsExactly(1L, 1L, 1L);
                }
                assertThat(page(0, post, null, null).at("/items/0/deleted").asBoolean()).isTrue();
                send(byOwner ? owner : stranger, delete(item(post, reply))).expect(204);
                assertThat(CommunityCommentIntegrationTest.this.counts(post)).containsExactly(0L, 0L, 0L);
                assertThat(ids(page(0, post, null, null))).isEmpty();
            }
        }

        @Test
        @DisplayName("should keep the last body author and first deletion time only in the database when a comment is deleted twice")
        void retained() throws Exception {
            long id = write(author, post, null);
            service.edit(post, author, new EditComment(id, "마지막 글", 1));
            service.delete(post, author, id);
            Instant first = time("SELECT deleted_at FROM community_comment WHERE id=?", id);
            service.delete(post, owner, id);
            assertThat(first).isNotNull();
            assertThat(time("SELECT deleted_at FROM community_comment WHERE id=?", id)).isEqualTo(first);
            assertThat(text(id)).isEqualTo("마지막 글");
            assertThat(number("SELECT member_id FROM community_comment WHERE id=?", id)).isEqualTo(author);
            assertThat(send(author, get(item(post, id))).body().toString()).doesNotContain("마지막 글");
        }

        @Test
        @DisplayName("should keep the reply under a masked root and refuse further replies when the reply commits before a waiting root deletion")
        void replyFirst() throws Exception {
            long root = seed(post, null, author);
            assertThat(overlap(() -> service.create(post, stranger, input(root)),
                    () -> second().delete(post, owner, root))).isEqualTo("OK");
            assertThat(page(0, post, null, null).at("/items/0")).isEqualTo(json.readTree(
                    "{\"id\":" + root + ",\"deleted\":true,\"hasReplies\":true}"));
            assertThat(page(0, post, root, null).at("/items/0/body").asText()).isEqualTo("원문");
            assertThat(page(stranger, post, root, null).required("canWrite").asBoolean()).isFalse();
            send(stranger, submit(post, input(root))).error(409, PARENT_DELETED);
            assertThat(stored(post)).isOne();
        }

        @Test
        @DisplayName("should leave no comments likes or linked requests and reject later changes with 404 when post deletion races comment changes")
        void postRace() throws Exception {
            long root = write(author, post, null);
            long theirs = write(stranger, post, root);
            service.delete(post, author, root);
            posts.like(author, post);
            var results = race(List.of(() -> posts.delete(streamer(owner), post),
                    () -> service.create(post, author, input(null)),
                    () -> second().edit(post, stranger, new EditComment(theirs, "변경", 1)),
                    () -> second().delete(post, owner, theirs)));
            assertThat(results.getFirst()).isEqualTo("OK");
            assertThat(results.subList(1, 4)).isSubsetOf("OK", POST_GONE, GONE);
            assertThat(rows(post)).isZero();
            assertThat(number("SELECT COUNT(*) FROM community_post WHERE id=?", post)).isZero();
            assertThat(number("SELECT COUNT(*) FROM community_post_like WHERE post_id=?", post)).isZero();
            assertThat(number("SELECT COUNT(*) FROM community_request WHERE post_id=? OR comment_id IN (?,?)", post, root, theirs)).isZero();
            send(author, submit(post, input(null))).error(404, POST_GONE);
            send(stranger, change(post, theirs, "변경", 1L)).error(404, POST_GONE);
            send(owner, delete(item(post, theirs))).error(404, POST_GONE);
            send(0, get(path(post))).error(404, POST_GONE);
        }

        @Test
        @DisplayName("should retain only the member kind and time of successes within sixty seconds when a post with visible and deleted comments is removed")
        void history() {
            write(author, post, null);
            age(author);
            long root = write(author, post, null);
            write(author, post, root);
            service.edit(post, author, new EditComment(root, "변경", 1));
            service.delete(post, author, root);
            assertThat(requests(author)).isEqualTo(4);
            posts.delete(streamer(owner), post);
            assertThat(rows(post)).isZero();
            assertThat(requests(author)).isEqualTo(3);
            assertThat(number("""
                    SELECT COUNT(*) FROM community_request WHERE member_id=? AND kind='COMMENT'
                    AND success_at > SYSTIMESTAMP-INTERVAL '1' MINUTE AND request_key IS NULL AND fingerprint IS NULL
                    AND processed_at IS NULL AND result_code IS NULL AND post_id IS NULL AND comment_id IS NULL
                    AND restriction_end IS NULL
                    """, author)).isEqualTo(3);
        }

        @Test
        @DisplayName("should match the stored count to undeleted rows when members concurrently add and delete comments on one post")
        void concurrentCount() throws Exception {
            long mine = seed(post, null, author);
            long theirs = seed(post, null, stranger);
            var app = second();
            assertThat(race(List.of(() -> service.create(post, author, input(null)), () -> app.create(post, stranger, input(null)),
                    () -> service.create(post, owner, input(null)), () -> app.delete(post, author, mine),
                    () -> service.delete(post, owner, mine), () -> app.delete(post, stranger, theirs)))).containsOnly("OK");
            assertThat(alive(post)).isEqualTo(3);
            assertThat(stored(post)).isEqualTo(3);
        }

        @Test
        @DisplayName("should return 404 without changes when a stranger an operator or the root author deletes a comment by another member or through another post")
        void permission() throws Exception {
            long root = write(author, post, null);
            long reply = write(owner, post, root);
            for (long member : List.of(stranger, operator, rival, author)) {
                send(member, delete(item(post, reply))).error(404, GONE);
                assertThat(page(member, post, root, null).at("/items/0/canDelete").asBoolean()).isFalse();
            }
            send(owner, delete(item(other, reply))).error(404, GONE);
            assertThat(deleted(reply)).isFalse();
            assertThat(stored(post)).isEqualTo(2);
            assertThat(page(owner, post, null, null).at("/items/0/canDelete").asBoolean()).isTrue();
        }

        @Test
        @DisplayName("should restore comments likes requests and the post when post deletion fails midway")
        void rollback() throws Exception {
            var input = input(null);
            long root = service.create(post, author, input).id();
            write(stranger, post, root);
            service.delete(post, author, root);
            posts.like(author, post);
            var queries = mock(CommunityPostMapper.class, delegatesTo(postMapper));
            doThrow(new DataAccessResourceFailureException("failure")).when(queries).deletePost(post, owner);
            var broken = new CommunityPostService(queries, restrictions, tx);
            assertThat(code(() -> broken.delete(streamer(owner), post))).isEqualTo(UNAVAILABLE);
            verify(queries).deletePost(post, owner);
            assertThat(rows(post)).isEqualTo(2);
            assertThat(alive(post)).isOne();
            assertThat(counts(post)).containsExactly(1L, 1L, 1L);
            assertThat(number("SELECT COUNT(*) FROM community_post_like WHERE post_id=?", post)).isOne();
            assertThat(service.create(post, author, input).id()).isEqualTo(root);
        }

        private List<Long> counts(long target) throws Exception {
            return CommunityCommentIntegrationTest.this.counts(target);
        }
    }

    @Nested
    class CleanupTests {
        private void history(String key, Instant processed, Instant success) {
            db.update("INSERT INTO community_request(member_id,kind,request_key,result_code,processed_at,success_at) VALUES(?,'COMMENT',?,?,?,?)",
                    author, key, key == null ? null : LIMITED, utc(processed), utc(success));
        }

        private SqlParameterValue utc(Instant at) {
            return new SqlParameterValue(Types.TIMESTAMP_WITH_TIMEZONE, at == null ? null : at.atOffset(ZoneOffset.UTC));
        }

        @Test
        @DisplayName("should clear comment history at sixty seconds and denials at twenty four hours but keep live registrations when more than one thousand rows expire")
        void cleanup() {
            var input = input(null);
            var created = service.create(post, author, input);
            age(author);
            Instant now = postMapper.now();
            db.update("""
                    INSERT INTO community_request(member_id,kind,processed_at,success_at)
                    SELECT ?,'COMMENT',?,? FROM dual CONNECT BY LEVEL<=1001
                    """, author, utc(now.minusSeconds(60)), utc(now.minusSeconds(60)));
            history(null, now.minusSeconds(60), now.minusSeconds(60).plusNanos(1000));
            String expired = key(), young = key();
            history(expired, now.minusSeconds(86400), null);
            history(young, now.minusSeconds(86400).plusNanos(1000), null);
            new CommunityRequestCleanup(clock(now)).cleanup();
            assertThat(requests(author)).isEqualTo(3);
            assertThat(number("SELECT COUNT(*) FROM community_request WHERE member_id=? AND request_key=?", author, young)).isOne();
            assertThat(service.create(post, author, input)).isEqualTo(created);
            assertThat(rows(post)).isOne();
        }
    }

    @Nested
    class CommunityCommentControllerTests {
        @Test
        @DisplayName("should forbid caching when returning comment lists and single comments")
        void privateRead() throws Exception {
            long id = write(author, post, null);
            for (String url : List.of(path(post), item(post, id))) {
                var response = send(author, get(url));
                response.expect(200);
                assertThat(response.cache()).contains("no-store");
            }
        }

        @Test
        @DisplayName("should return 401 when a guest posts edits or deletes a comment")
        void anonymous() throws Exception {
            for (var request : List.of(submit(post, input(null)), change(post, 1, "변경", 1L), delete(item(post, 1)))) {
                send(0, request).error(401, "UNAUTHENTICATED");
            }
        }
    }
}
