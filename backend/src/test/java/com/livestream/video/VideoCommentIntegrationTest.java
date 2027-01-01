package com.livestream.video;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.AdditionalAnswers.delegatesTo;
import static org.mockito.Mockito.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.livestream.TestcontainersConfiguration;
import com.livestream.UniqueSuffix;
import com.livestream.chat.ChatRestrictionService;
import com.livestream.member.LoginMember;
import com.livestream.member.Role;
import java.sql.Timestamp;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.stream.*;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationContext;
import org.springframework.context.annotation.Import;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.UncategorizedSQLException;
import org.springframework.jdbc.core.SqlParameterValue;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.method.annotation.AuthenticationPrincipalArgumentResolver;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.bind.annotation.RestControllerAdvice;

@SpringBootTest
@AutoConfigureMockMvc
@Import(TestcontainersConfiguration.class)
class VideoCommentIntegrationTest {
    @Autowired JdbcTemplate db;
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired ApplicationContext context;
    @Autowired VideoCommentService service;
    @Autowired VideoCommentMapper comments;
    @Autowired VideoMapper videos;
    @Autowired VideoCleanup cleanup;
    @Autowired ChatRestrictionService restrictions;
    @Autowired TransactionTemplate tx;
    @MockitoBean VideoStore store;
    private long stranger, owner, author, viewer, channel, video, other;
    private static final String DENIED = "이 채널에서 활동이 제한되었습니다";
    private static final String UNTIL = "3월 4일 14:06까지 " + DENIED;
    private static final Instant END = Instant.parse("2099-03-04T05:06:00Z");

    @BeforeEach
    void setup() {
        stranger = member("MEMBER");
        owner = member("STREAMER");
        author = member("MEMBER");
        viewer = member("STREAMER");
        channel = channel(owner);
        video = video(channel, "REPLAY");
        other = video(channel(viewer), "UPLOAD");
    }

    @AfterEach
    void clean() {
        db.update("DELETE FROM chat_restriction WHERE channel_id=?", channel);
        if (number("SELECT COUNT(*) FROM user_tables WHERE table_name='VIDEO_COMMENT'") == 1) {
            db.update("DELETE FROM video_comment_request WHERE member_id IN (?,?,?)", owner, author, viewer);
            db.update("DELETE FROM video_comment WHERE video_id IN (?,?)", video, other);
        }
        db.update("DELETE FROM video WHERE id IN (?,?)", video, other);
        db.update("DELETE FROM channel WHERE member_id IN (?,?)", owner, viewer);
        db.update("DELETE FROM member WHERE id IN (?,?,?,?)", owner, author, viewer, stranger);
    }

    private long number(String sql, Object... params) {
        return db.queryForObject(sql, Long.class, params);
    }

    private long member(String role) {
        String name = "글" + UniqueSuffix.next();
        db.update("INSERT INTO member(email,password_hash,nickname,role) VALUES(?,'x',?,?)",
                name + "@example.com", name, role);
        return number("SELECT id FROM member WHERE nickname=?", name);
    }

    private String nickname(long id) {
        return db.queryForObject("SELECT nickname FROM member WHERE id=?", String.class, id);
    }

    private long channel(long member) {
        db.update("INSERT INTO channel(member_id,name,title) VALUES(?,?,'제목')", member, nickname(member));
        return number("SELECT id FROM channel WHERE member_id=?", member);
    }

    private long video(long channelId, String kind) {
        String name = key();
        db.update("""
                INSERT INTO video(channel_id,kind,status,is_public,title,object_name,duration_seconds,size_bytes)
                VALUES(?,?,'READY',1,'영상',?,90,200)
                """, channelId, kind, name);
        return number("SELECT id FROM video WHERE object_name=?", name);
    }

    private String key() { return UUID.randomUUID().toString(); }
    private String path(long id) { return "/api/videos/" + id + "/comments"; }
    private String item(long id) { return path(video) + "/" + id; }
    private long successes() {
        return number("SELECT COUNT(success_at) FROM video_comment_request WHERE member_id=?", author);
    }
    private long requests() {
        return number("SELECT COUNT(*) FROM video_comment_request WHERE member_id=?", author);
    }
    private long posts() {
        return number("SELECT COUNT(*) FROM video_comment WHERE member_id=?", author);
    }

    private long add(long member, long target, Long parent) {
        return service.create(target, member, new CreateComment("원문", parent, key())).id();
    }

    private long root() { return add(author, video, null); }

    private void restrict(Instant end) {
        db.update("DELETE FROM chat_restriction WHERE channel_id=?", channel);
        db.update("""
                INSERT INTO chat_restriction(channel_id,member_id,reason,restricted_at,expires_at)
                VALUES(?,?,'비밀사유',SYS_EXTRACT_UTC(SYSTIMESTAMP),?)
                """, channel, author, end == null ? null : Timestamp.valueOf(LocalDateTime.ofInstant(end, ZoneOffset.UTC)));
    }

    private MockHttpServletRequestBuilder submit(long target, Long parent, String body, String key) throws Exception {
        var request = post(path(target)).content(json.writeValueAsBytes(new VideoCommentController.Post(body, parent)));
        return key == null ? request : request.header("Idempotency-Key", key);
    }

    private MockHttpServletRequestBuilder edit(long id, String body, Long version) throws Exception {
        return patch(item(id)).content(json.writeValueAsBytes(new VideoCommentController.Edit(body, version)));
    }

    private record Response(int status, JsonNode body) {
        JsonNode expect(int expected) {
            assertThat(status).as(body.toString()).isEqualTo(expected);
            return body;
        }

        void error(int status, String code) {
            assertThat(expect(status).path("code").asText()).isEqualTo(code);
        }
    }

    private Response send(MockMvc app, long actor, MockHttpServletRequestBuilder request) throws Exception {
        Role role = actor == owner ? Role.STREAMER : actor == viewer ? Role.OPERATOR : Role.MEMBER;
        var auth = UsernamePasswordAuthenticationToken.authenticated(new LoginMember(actor, role), null, List.of());
        if (actor != 0) {
            if (app == mvc) request.with(authentication(auth));
            else SecurityContextHolder.getContext().setAuthentication(auth);
        }
        try {
            var response = app.perform(request.header("Origin", "http://localhost:8000")
                    .contentType("application/json")).andReturn().getResponse();
            return new Response(response.getStatus(), json.readTree(response.getContentAsByteArray()));
        } finally {
            SecurityContextHolder.clearContext();
        }
    }

    private Response send(long actor, MockHttpServletRequestBuilder request) throws Exception {
        return send(mvc, actor, request);
    }

    private MockMvc secondApp(VideoCommentMapper mapper, ChatRestrictionService chat) {
        var second = new VideoCommentService(mapper, videos, chat, tx);
        return MockMvcBuilders.standaloneSetup(new VideoCommentController(second))
                .setCustomArgumentResolvers(new AuthenticationPrincipalArgumentResolver())
                .setControllerAdvice(context.getBeansWithAnnotation(RestControllerAdvice.class).values().toArray())
                .build();
    }

    private MockMvc secondApp() { return secondApp(comments, restrictions); }

    private JsonNode page(long id, long member, Long parent, String cursor) throws Exception {
        var request = get(path(id));
        if (parent != null) request.param("parentId", parent.toString());
        if (cursor != null) request.param("cursor", cursor);
        return send(member, request).expect(200);
    }

    private List<Long> ids(JsonNode page) {
        return StreamSupport.stream(page.required("items").spliterator(), false)
                .map(row -> row.required("id").longValue()).toList();
    }

    private void hidden(JsonNode body) {
        assertThat(body.toString()).doesNotContain("원문", "末文", nickname(author), "memberId", "nickname", "\"body\"");
    }

    private void seed(long target, Long parent, int count) {
        db.update("""
                INSERT INTO video_comment(video_id,parent_id,member_id,body,created_at,version)
                SELECT ?,?,?,'기록',TIMESTAMP '2025-01-01 00:00:00.123456',1 FROM dual CONNECT BY LEVEL<=?
                """, target, new SqlParameterValue(java.sql.Types.NUMERIC, parent), author, count);
    }

    private void remove(long id) {
        db.update("UPDATE video_comment SET deleted_at=SYSTIMESTAMP WHERE id=?", id);
    }

    private void fill(long member, int count) {
        db.update("""
                INSERT INTO video_comment_request(member_id,video_id,processed_at,success_at)
                SELECT ?,?,SYSTIMESTAMP AT TIME ZONE 'UTC',SYSTIMESTAMP AT TIME ZONE 'UTC'
                FROM dual CONNECT BY LEVEL<=?
                """, member, video, count);
    }

    @Nested
    class ListComments {
        @Test
        @DisplayName("should page tied roots newest first and replies oldest first in twenty plus one when a cursor row is deleted and earlier rows are inserted")
        void tied() throws Exception {
            for (long target : List.of(video, other)) {
                long parent = add(owner, target, null);
                seed(target, null, 20);
                seed(target, parent, 21);
                for (Long scope : Arrays.asList(null, parent)) {
                    var first = page(target, 0, scope, null);
                    var expected = db.queryForList("SELECT id FROM video_comment WHERE video_id=? AND "
                            + (scope == null ? "parent_id IS NULL ORDER BY created_at DESC,id DESC" :
                            "parent_id=" + parent + " ORDER BY created_at,id"), Long.class, target);
                    assertThat(ids(first)).hasSize(20).isEqualTo(expected.subList(0,20));
                    assertThat(first.required("canWrite").booleanValue()).isFalse();
                    remove(expected.get(19));
                    seed(target, scope, 1);
                    db.update("UPDATE video_comment SET created_at=? WHERE id=(SELECT MAX(id) FROM video_comment WHERE video_id=?)",
                            Timestamp.valueOf(scope == null ? "2099-01-01 00:00:00" : "2020-01-01 00:00:00"), target);
                    var last = page(target, 0, scope, first.required("nextCursor").textValue());
                    assertThat(ids(last)).containsExactly(expected.getLast());
                    assertThat(last.required("nextCursor").isNull()).isTrue();
                }
            }
        }

        @Test
        @DisplayName("should return no cursor for twenty visible rows and a precise cursor for twenty one when deleted rows and fractional times are interleaved")
        void size() throws Exception {
            long parent = root();
            for (Long scope : Arrays.asList(null, parent)) {
                seed(video, scope, scope == null ? 20 : 21);
                remove(number("SELECT MAX(id) FROM video_comment WHERE video_id=?", video));
                var first = page(video, author, scope, null);
                assertThat(ids(first)).hasSize(20);
                assertThat(first.required("nextCursor").isNull()).isTrue();
                seed(video, scope, 1);
                db.update("UPDATE video_comment SET created_at=? WHERE id=(SELECT MAX(id) FROM video_comment WHERE video_id=?)",
                        Timestamp.valueOf(scope == null ? "2025-01-01 00:00:00.123455" : "2025-01-01 00:00:00.123457"), video);
                var next = page(video, author, scope, null);
                assertThat(ids(next)).hasSize(20);
                assertThat(ids(page(video, author, scope, next.required("nextCursor").asText())))
                        .containsExactly(number("SELECT MAX(id) FROM video_comment WHERE video_id=?", video));
            }
        }

        @Test
        @DisplayName("should return 400 when a cursor is malformed or belongs to another video or parent")
        void cursor() throws Exception {
            long parent = root();
            long another = root();
            seed(video, parent, 21);
            var cursor = page(video, author, parent, null).required("nextCursor").asText();
            for (var invalid : List.of(get(path(other)).param("parentId", "" + parent).param("cursor", cursor),
                    get(path(video)).param("parentId", "" + another).param("cursor", cursor),
                    get(path(video)).param("cursor", cursor), get(path(video)).param("cursor", "###"))) {
                send(author, invalid).error(400, "INVALID_INPUT");
            }
        }

        @Test
        @DisplayName("should allow existing reply reads edits and deletion but no new writes when a deleted root still has replies")
        void survivingReply() throws Exception {
            long parent = add(viewer, video, null);
            long reply = add(author, video, parent);
            service.delete(video, owner, parent);
            JsonNode list = page(video, author, parent, null);
            assertThat(list.required("canWrite").asBoolean()).isFalse();
            assertThat(ids(list)).containsExactly(reply);
            assertThat(list.at("/items/0/canEdit").asBoolean()).isTrue();
            send(author, edit(reply, "남은 답글", 1L)).expect(204);
            assertThat(send(0, get(item(reply))).expect(200).path("body").asText()).isEqualTo("남은 답글");
            send(author, delete(item(reply))).expect(204);
            assertThat(ids(page(video, 0, null, null))).isEmpty();
        }

        @Test
        @DisplayName("should omit removed replies and childless roots and return 404 without author or body on single reads when posts are deleted")
        void removed() throws Exception {
            long parent = root();
            long reply = add(author, video, parent);
            service.delete(video, owner, reply);
            service.delete(video, owner, parent);
            for (long member : List.of(0L, owner, author)) {
                for (long id : List.of(parent, reply)) {
                    var result = send(member, get(item(id)));
                    result.error(404, "VIDEO_COMMENT_NOT_FOUND");
                    hidden(result.body());
                }
                for (Long scope : Arrays.asList(null, parent)) {
                    var list = page(video, member, scope, null);
                    assertThat(ids(list)).isEmpty();
                    hidden(list);
                }
            }
        }

        @Test
        @DisplayName("should show timed and permanent limits without reasons but allow reading self deletion and other channel writes when restricted")
        void limited() throws Exception {
            for (Instant end : Arrays.asList(END, null)) {
                long id = add(author, video, null);
                restrict(end);
                var list = page(video, author, null, null);
                assertThat(list.required("restrictionMessage").asText()).isEqualTo(end == null ? DENIED : UNTIL);
                assertThat(list.toString()).doesNotContain("비밀사유");
                assertThat(list.required("canWrite").asBoolean()).isFalse();
                assertThat(list.at("/items/0/canEdit").asBoolean()).isFalse();
                assertThat(list.at("/items/0/canDelete").asBoolean()).isTrue();
                assertThat(ids(list)).containsExactly(id);
                send(author, delete(item(id))).expect(204);
                send(author, submit(other, null, "다른 채널", key())).expect(201);
                db.update("DELETE FROM chat_restriction WHERE channel_id=?", channel);
            }
        }

        @Test
        @DisplayName("should allow only owner reads and deletes and restore remaining posts on reopening when a video becomes private")
        void privacy() throws Exception {
            long id = root();
            long reply = add(owner, video, id);
            db.update("UPDATE video SET is_public=0 WHERE id=?", video);
            var list = page(video, owner, null, null);
            assertThat(ids(list)).containsExactly(id);
            assertThat(list.required("canWrite").asBoolean()).isFalse();
            assertThat(send(owner, get(item(reply))).expect(200).required("canEdit").asBoolean()).isFalse();
            for (long actor : List.of(0L, author)) {
                send(actor, get(path(video))).error(404, "VIDEO_NOT_FOUND");
                send(actor, get(item(id))).error(404, "VIDEO_NOT_FOUND");
            }
            send(author, delete(item(id))).error(404, "VIDEO_NOT_FOUND");
            send(owner, delete(item(reply))).expect(204);
            db.update("UPDATE video SET is_public=1 WHERE id=?", video);
            assertThat(ids(page(video, 0, null, null))).containsExactly(id);
        }

        @Test
        @DisplayName("should return VIDEO_NOT_FOUND to the owner on every route when the video is saving failed deleting or missing")
        void inaccessible() throws Exception {
            long id = add(owner, video, null);
            for (String state : List.of("PROCESSING","RECORDING","UPLOADING","FAILED","DELETING","MISSING")) {
                long target = state.equals("MISSING") ? -1 : video;
                if (target == video) db.update("UPDATE video SET status=? WHERE id=?", state, video);
                for (var request : List.of(get(path(target)), get(path(target)+"/"+id),
                        submit(target, null, "새 글", key()), patch(path(target)+"/"+id).content("{\"body\":\"새 글\",\"version\":1}"),
                        delete(path(target)+"/"+id))) {
                    send(owner, request).error(404, "VIDEO_NOT_FOUND");
                }
            }
        }

        @Test
        @DisplayName("should keep reads and authorized deletion but disable writing and editing with retry advice when only restriction lookup fails")
        void unknownRestriction() throws Exception {
            long id = root();
            var app = secondApp(comments, failed(ChatRestrictionService.class));
            var page = send(app, author, get(path(video))).expect(200);
            assertThat(ids(page)).containsExactly(id);
            assertThat(page.required("canWrite").asBoolean()).isFalse();
            assertThat(page.required("restrictionMessage").asText()).isEqualTo("잠시 후 다시 시도해 주세요");
            assertThat(page.at("/items/0/canEdit").asBoolean()).isFalse();
            assertThat(page.at("/items/0/canDelete").asBoolean()).isTrue();
            send(app, viewer, delete(item(id))).error(404, "VIDEO_COMMENT_NOT_FOUND");
            send(app, author, delete(item(id))).expect(204);
        }

        @Test
        @DisplayName("should return 503 without posts when video access cannot be checked")
        void noAccessDecision() throws Exception {
            long id = root();
            var app = secondApp(failed(VideoCommentMapper.class), restrictions);
            for (var request : List.of(get(path(video)), get(item(id)))) {
                var result = send(app, author, request);
                result.error(503, "SERVICE_UNAVAILABLE");
                hidden(result.body());
            }
        }
    }

    private <T> T failed(Class<T> type) {
        return mock(type, invocation -> { throw new DataAccessResourceFailureException("장애"); });
    }

    @Nested
    class Create {
        @Test
        @DisplayName("should return 201 with only an id and read the current nickname and creation time when a member posts a root and a reply then renames")
        void renamed() throws Exception {
            Long parent = null;
            for (int i = 0; i < 2; i++) {
                var posted = send(author, submit(video, parent, "원문", key())).expect(201);
                assertThat(posted.size()).isOne();
                long id = posted.required("id").longValue();
                var before = page(video, 0, parent, null).at("/items/0");
                assertThat(before.path("id").longValue()).isEqualTo(id);
                assertThat(before.path("nickname").asText()).isEqualTo(nickname(author));
                assertThat(Instant.parse(before.required("createdAt").asText())).isEqualTo(
                        db.queryForObject("SELECT created_at FROM video_comment WHERE id=?", Timestamp.class, id)
                                .toInstant());
                String name = "새" + UniqueSuffix.next();
                db.update("UPDATE member SET nickname=? WHERE id=?", name, author);
                assertThat(page(video, 0, parent, null).at("/items/0/nickname").asText()).isEqualTo(name);
                assertThat(send(0, get(item(id))).expect(200).path("nickname").asText()).isEqualTo(name);
                parent = id;
            }
        }

        @Test
        @DisplayName("should store trimmed plain text with inner LF when posts and edits contain CRLF and CR")
        void normalize() throws Exception {
            long id = send(author, submit(video, null, "  <b>가</b>\r\n나\r다  ", key())).expect(201).required("id").asLong();
            assertThat(text(id)).isEqualTo("<b>가</b>\n나\n다");
            send(author, edit(id, " 가\r\n 나\r다 ", 1L)).expect(204);
            assertThat(text(id)).isEqualTo("가\n 나\n다");
        }

        @Test
        @DisplayName("should reuse the original id and success count when a lost response is retried with equivalent normalized text")
        void lost() throws Exception {
            String key = key();
            var first = send(author, submit(video, null, " 본문\r\n글 ", key)).expect(201);
            var again = send(author, submit(video, null, "본문\n글", key)).expect(201);
            assertThat(again).isEqualTo(first);
            assertThat(posts()).isOne();
            assertThat(successes()).isOne();
        }

        @Test
        @DisplayName("should create separate posts when a member changes keys or another member uses the same key")
        void distinct() throws Exception {
            String key = key();
            long id = send(author, submit(video, null, "글", key)).expect(201).required("id").asLong();
            long second = send(author, submit(video, null, "글", key())).expect(201).required("id").asLong();
            long third = send(viewer, submit(video, null, "글", key)).expect(201).required("id").asLong();
            assertThat(List.of(id, second, third)).doesNotHaveDuplicates();
            assertThat(number("SELECT member_id FROM video_comment WHERE id=?", third)).isEqualTo(viewer);
            assertThat(successes()).isEqualTo(2);
        }

        @Test
        @DisplayName("should accept a fresh key when a restriction is released or expires")
        void released() throws Exception {
            restrict(END);
            send(author, submit(video, null, "글", key())).expect(403);
            db.update("DELETE FROM chat_restriction WHERE channel_id=?", channel);
            send(author, submit(video, null, "글", key())).expect(201);
            restrict(Instant.EPOCH);
            send(author, submit(video, null, "글", key())).expect(201);
            assertThat(successes()).isEqualTo(2);
        }

        @Test
        @DisplayName("should accept one and five hundred visible characters and four thousand bytes when creating and editing")
        void limits() throws Exception {
            for (String body : List.of("가", "가".repeat(500), fourThousand())) {
                long id = send(author, submit(video, null, "  " + body, key())).expect(201).required("id").asLong();
                assertThat(text(id)).isEqualTo(body);
                long owned = add(owner, video, id);
                send(owner, edit(owned, body+" ", 1L)).expect(204);
                assertThat(text(owned)).isEqualTo(body);
                db.update("UPDATE video_comment_request SET success_at=TIMESTAMP '2000-01-01 00:00:00' WHERE member_id=?", owner);
            }
        }

        @Test
        @DisplayName("should return only the initial id without resurrection when the post or its parent was deleted before retry")
        void deletedReplay() throws Exception {
            long parent = root();
            String key = key();
            JsonNode created = send(author, submit(video, parent, "원문", key)).expect(201);
            for (long id : List.of(parent, created.required("id").asLong())) {
                service.delete(video, owner, id);
                JsonNode retry = send(author, submit(video, parent, "원문", key)).expect(201);
                assertThat(retry).isEqualTo(created);
                hidden(retry);
                assertThat(number("SELECT COUNT(*) FROM video_comment WHERE id=? AND deleted_at IS NOT NULL", id)).isOne();
            }
            assertThat(posts()).isEqualTo(2);
            assertThat(successes()).isEqualTo(2);
        }

        @Test
        @DisplayName("should return 404 when replying to another video or to a reply")
        void invalidParent() throws Exception {
            long parent = add(owner, video, null);
            for (long id : List.of(add(owner, other, null), add(owner, video, parent))) {
                send(author, submit(video, id, "시도", key())).error(404, "VIDEO_COMMENT_NOT_FOUND");
            }
            assertThat(successes()).isZero();
            assertThat(posts()).isZero();
        }

        @Test
        @DisplayName("should reject without storing or counting a change when a post or edit contains only a nonbreaking space")
        void nonbreakingSpace() throws Exception {
            long id = root();
            for (var request : List.of(submit(video,null,"\u00a0",key()),edit(id,"\u00a0",1L))) {
                var response = send(author,request);
                response.error(400,"INVALID_INPUT");
                assertThat(response.body().path("message").asText()).contains("입력");
            }
            assertThat(text(id)).isEqualTo("원문");
            assertThat(posts()).isOne();
            assertThat(requests()).isOne();
            assertThat(successes()).isOne();
        }

        @Test
        @DisplayName("should reject without storing or counting a change when a post or edit contains only invisible characters")
        void invisibleText() throws Exception {
            long id = root();
            for (String invisible : List.of("\u200b", "\u3164", "\u200b \u3164\n\ufe0f")) {
                for (var request : List.of(submit(video, null, invisible, key()), edit(id, invisible, 1L))) {
                    var response = send(author, request);
                    response.error(400, "INVALID_INPUT");
                    assertThat(response.body().path("message").asText()).isEqualTo("본문을 입력해 주세요");
                }
            }
            assertThat(text(id)).isEqualTo("원문");
            assertThat(posts()).isOne();
            assertThat(requests()).isOne();
            assertThat(successes()).isOne();
        }

        @Test
        @DisplayName("should store the text unchanged when invisible characters accompany visible ones in a post or edit")
        void invisibleCharactersInVisibleText() throws Exception {
            String body = "\u200b👨\u200D👩\u200D👧\u200D👦\u3164";
            long id = send(author, submit(video, null, body, key())).expect(201).required("id").asLong();
            assertThat(text(id)).isEqualTo(body);
            long edited = root();
            send(author, edit(edited, body, 1L)).expect(204);
            assertThat(text(edited)).isEqualTo(body);
        }

        @Test
        @DisplayName("should return 400 with a reason and no writes when post or edit text is missing blank five hundred one characters or four thousand one bytes")
        void invalidText() throws Exception {
            long id = root();
            for (String invalid : Arrays.asList(null, " \n\t ", "가".repeat(501), fourThousand()+"c")) {
                String reason = invalid == null || invalid.isBlank() ? "입력" : invalid.endsWith("c") ? "4,000바이트" : "500자";
                for (var request : List.of(submit(video, null, invalid, key()), edit(id, invalid, 1L))) {
                    var response = send(author, request);
                    response.error(400, "INVALID_INPUT");
                    assertThat(response.body().path("message").asText()).contains(reason);
                }
            }
            assertThat(text(id)).isEqualTo("원문");
            assertThat(requests()).isOne();
            assertThat(posts()).isOne();
        }

        @Test
        @DisplayName("should return 401 when a guest posts edits or deletes")
        void guest() throws Exception {
            for (var request : List.of(submit(video, null, "글", key()), edit(1,"글",1L), delete(item(1)))) {
                send(0, request).error(401, "UNAUTHENTICATED");
            }
        }

        @Test
        @DisplayName("should return 422 without changing the first record when reusing a key for a different body parent or video")
        void reused() throws Exception {
            String key = key();
            long parent = add(owner, video, null);
            var first = send(author, submit(video, parent, "글", key)).expect(201);
            for (var changed : List.of(submit(video, parent, "변경", key), submit(video, null, "글", key),
                    submit(other, parent, "글", key))) {
                send(author, changed).error(422, "VIDEO_COMMENT_KEY_REUSED");
            }
            assertThat(send(author, submit(video, parent, "글", key)).expect(201)).isEqualTo(first);
            assertThat(requests()).isOne();
            assertThat(posts()).isOne();
        }

        @Test
        @DisplayName("should return 400 without recording a request when the key is missing or malformed")
        void badKey() throws Exception {
            for (String value : Arrays.asList(null,"","1-2-3-4-5",key()+"a")) {
                send(author, submit(video, null, "글", value)).error(400, "INVALID_INPUT");
            }
            assertThat(requests()).isZero();
        }

        @Test
        @DisplayName("should reject posts and edits with 403 and the correct end or permanent notice when the channel restricts the member")
        void restricted() throws Exception {
            long id = root();
            for (Instant end : Arrays.asList(END, null)) {
                restrict(end);
                for (var request : List.of(submit(video, null, "글", key()), edit(id,"글",1L))) {
                    var denied = send(author, request);
                    denied.error(403,"CHANNEL_RESTRICTED");
                    assertThat(denied.body().path("message").asText()).isEqualTo(end == null ? DENIED : UNTIL);
                    assertThat(denied.body().toString()).doesNotContain("비밀사유");
                }
            }
            assertThat(text(id)).isEqualTo("원문");
            assertThat(successes()).isOne();
        }

        @Test
        @DisplayName("should reject owner writes with 403 and other access with 404 including retries when a public video turns private")
        void privateRetry() throws Exception {
            for (long actor : List.of(owner, author)) {
                String key = key();
                long id = send(actor, submit(video,null,"글", key)).expect(201).required("id").asLong();
                db.update("UPDATE video SET is_public=0 WHERE id=?", video);
                for (var request : List.of(submit(video,null,"글", key), submit(video,null,"글", key()),
                        edit(id,"시도",1L))) {
                    if (actor == owner) send(actor, request).error(403, "VIDEO_COMMENT_CLOSED");
                    else send(actor, request).error(404, "VIDEO_NOT_FOUND");
                }
                assertThat(number("SELECT COUNT(*) FROM video_comment_request WHERE member_id=?", actor)).isOne();
                assertThat(text(id)).isEqualTo("글");
                db.update("UPDATE video SET is_public=1 WHERE id=?", video);
            }
        }

        @Test
        @DisplayName("should return 503 without writes when restriction lookup fails on create or edit")
        void unknownRestriction() throws Exception {
            long id = root();
            var app = secondApp(comments, failed(ChatRestrictionService.class));
            send(app, author, submit(video, null,"장애", key())).error(503, "SERVICE_UNAVAILABLE");
            send(app, author, edit(id,"장애",1L)).error(503, "SERVICE_UNAVAILABLE");
            assertThat(posts()).isOne();
            assertThat(requests()).isOne();
            assertThat(text(id)).isEqualTo("원문");
        }

        @Test
        @DisplayName("should deny a sixth success just before sixty seconds and admit it at exactly sixty when an earlier post was deleted")
        void minute() throws Exception {
            long id = root();
            service.delete(video, author, id);
            fill(author, 4);
            Instant now = comments.now();
            db.update("UPDATE video_comment_request SET success_at=? WHERE member_id=? AND comment_id=?",
                    Timestamp.from(now.minusSeconds(60).plusNanos(1000)), author, id);
            var app = fixed(now);
            send(app, author, submit(video, null, "시도", key())).error(429,"VIDEO_COMMENT_RATE_LIMITED");
            send(fixed(now.plusNanos(1000)), author, submit(video, null, "시도", key())).expect(201);
            assertThat(successes()).isEqualTo(6);
        }

        @Test
        @DisplayName("should count only committed changes when rejections replays and failed writes precede the fifth success")
        void failedSave() throws Exception {
            var mapper = mock(VideoCommentMapper.class, delegatesTo(comments));
            String first = key();
            var response = send(author, submit(video,null,"글",first)).expect(201);
            send(author, submit(video,-1L,"글",key())).expect(404);
            assertThat(send(author, submit(video,null,"글",first)).expect(201)).isEqualTo(response);
            doAnswer(call -> {
                call.getMethod().invoke(comments, call.getArguments());
                throw new DataAccessResourceFailureException("저장 실패");
            }).when(mapper).insertComment(anyLong(), any(), anyLong(), anyString(), any());
            send(secondApp(mapper, restrictions), author, submit(video,null,"실패", key())).expect(503);
            assertThat(posts()).isOne();
            assertThat(successes()).isOne();
            assertThat(requests()).isEqualTo(2);
            fill(author,3);
            send(author, submit(video,null,"다섯째",key())).expect(201);
            assertThat(successes()).isEqualTo(5);
        }

        @Test
        @DisplayName("should replay 404 409 403 and 429 just before twenty four hours and reevaluate at expiry when cleanup has not run")
        void expiry() throws Exception {
            long parent = add(owner, video, null);
            service.delete(video, owner, parent);
            var keys = List.of(key(), key(), key(), key());
            Instant now = comments.now();
            var initial = fixed(now);
            send(initial,author,submit(video,-1L,"글",keys.get(0))).expect(404);
            send(initial,author,submit(video,parent,"글",keys.get(1))).expect(409);
            restrict(END);
            send(initial,author,submit(video,null,"글",keys.get(2))).expect(403);
            db.update("DELETE FROM chat_restriction WHERE channel_id=?",channel);
            fill(author,5);
            now = comments.now();
            send(fixed(now),author,submit(video,null,"글",keys.get(3))).expect(429);
            db.update("UPDATE video_comment_request SET processed_at=? WHERE member_id=? AND success_at IS NULL",
                    Timestamp.from(now),author);
            assertThat(requests()).isEqualTo(9);
            var before = fixed(now.plusSeconds(86400).minusNanos(1000));
            var at = fixed(now.plusSeconds(86400));
            Long[] targets = {-1L, parent, null, null};
            int[] status = {404,409,403,429};
            for (int i=0; i<4; i++) {
                send(before,author,submit(video,targets[i],"글",keys.get(i))).expect(status[i]);
            }
            assertThat(number("SELECT COUNT(*) FROM video_comment_request WHERE member_id=? AND processed_at=? AND success_at IS NULL",
                    author,Timestamp.from(now))).isEqualTo(4);
            for (int i=0; i<4; i++) {
                send(at,author,submit(video,targets[i],"글",keys.get(i))).expect(i<2 ? status[i] : 201);
            }
            assertThat(number("SELECT COUNT(*) FROM video_comment_request WHERE member_id=? AND processed_at=?",
                    author,Timestamp.from(now.plusSeconds(86400)))).isEqualTo(4);
        }

        @Test
        @DisplayName("should replay the original end or permanent notice when the current restriction has changed")
        void originalRestriction() throws Exception {
            for (Instant end : Arrays.asList(END, null)) {
                restrict(end);
                String key = key();
                var denial = send(author, submit(video, null, "글", key)).expect(403);
                assertThat(denial.path("message").asText()).isEqualTo(end == null ? DENIED : UNTIL);
                restrict(end == null ? END : null);
                assertThat(send(author, submit(video,null,"글",key)).expect(403)).isEqualTo(denial);
            }
            assertThat(successes()).isZero();
            assertThat(requests()).isEqualTo(2);
        }
    }

    private String fourThousand() { return "a" + "\u0301".repeat(1999) + "b"; }

    private String text(long id) {
        return db.queryForObject("SELECT body FROM video_comment WHERE id=?", String.class, id);
    }

    private MockMvc fixed(Instant now) {
        var mapper = mock(VideoCommentMapper.class, delegatesTo(comments));
        doReturn(now).when(mapper).now();
        return secondApp(mapper, restrictions);
    }

    @Nested
    class Edit {
        @Test
        @DisplayName("should return 204 and advance version one to two without reordering when the author edits a root or reply")
        void edits() throws Exception {
            long parent = root();
            long reply = add(author, video, parent);
            add(viewer, video, null);
            add(viewer, video, parent);
            for (long id : List.of(parent, reply)) {
                Long scope = id == parent ? null : parent;
                var before = page(video,author,scope,null);
                var first = send(author,get(item(id))).expect(200);
                assertThat(first.required("version").longValue()).isOne();
                assertThat(first.required("editedAt").isNull()).isTrue();
                send(author,edit(id,"수정",1L)).expect(204);
                var changed = send(author,get(item(id))).expect(200);
                assertThat(changed.required("version").longValue()).isEqualTo(2);
                assertThat(changed.required("editedAt").isTextual()).isTrue();
                assertThat(changed.required("createdAt")).isEqualTo(first.required("createdAt"));
                assertThat(changed.path("body").asText()).isEqualTo("수정");
                assertThat(ids(page(video,author,scope,null))).isEqualTo(ids(before));
            }
        }

        @Test
        @DisplayName("should return 404 before restriction then 403 before conflict and 409 before 429 when multiple edit checks fail")
        void precedence() throws Exception {
            long id = root();
            long foreign = add(owner,video,null);
            send(author,edit(id,"변경",1L)).expect(204);
            fill(author,3);
            restrict(null);
            send(author,edit(foreign,"시도",1L)).error(404,"VIDEO_COMMENT_NOT_FOUND");
            send(author,edit(id,"시도",1L)).error(403,"CHANNEL_RESTRICTED");
            db.update("DELETE FROM chat_restriction WHERE channel_id=?",channel);
            var stale = send(author,edit(id,"시도",1L));
            stale.error(409,"VIDEO_COMMENT_CONFLICT");
            hidden(stale.body());
            send(author,edit(id,"시도",2L)).error(429,"VIDEO_COMMENT_RATE_LIMITED");
            assertThat(text(id)).isEqualTo("변경");
            assertThat(successes()).isEqualTo(5);
        }

        @Test
        @DisplayName("should return 404 even for the channel owner when editing a post by someone else or targeting a missing or foreign post")
        void wrongTarget() throws Exception {
            long id = root();
            long foreign = add(author,other,null);
            for (long actor : List.of(owner,viewer)) {
                send(actor,edit(id,"시도",1L)).error(404,"VIDEO_COMMENT_NOT_FOUND");
            }
            for (long wrong : List.of(foreign,-1L)) {
                send(author,edit(wrong,"시도",1L)).error(404,"VIDEO_COMMENT_NOT_FOUND");
                send(author,get(item(wrong))).error(404,"VIDEO_COMMENT_NOT_FOUND");
            }
            assertThat(text(id)).isEqualTo("원문");
            assertThat(text(foreign)).isEqualTo("원문");
        }

        @Test
        @DisplayName("should return 400 without changes when the version is missing or zero")
        void badVersion() throws Exception {
            long id = root();
            for (Long version : Arrays.asList(null,0L)) {
                send(author,edit(id,"시도",version)).error(400,"INVALID_INPUT");
            }
            assertThat(text(id)).isEqualTo("원문");
            assertThat(successes()).isOne();
        }
    }

    @Nested
    class Delete {
        @Test
        @DisplayName("should return 204 twice and retain the last text author and first deletion time when the author or channel owner removes a root or reply")
        void twice() throws Exception {
            for (long actor : List.of(author, owner)) {
                long parent = root();
                long reply = add(author,video,parent);
                for (long id : List.of(reply,parent)) {
                    service.edit(video,author,new EditComment(id,"末文",1));
                    send(actor,delete(item(id))).expect(204);
                    var first = db.queryForObject("SELECT deleted_at FROM video_comment WHERE id=?",Timestamp.class,id);
                    assertThat(first).isNotNull();
                    send(actor,delete(item(id))).expect(204);
                    assertThat(db.queryForObject("SELECT deleted_at FROM video_comment WHERE id=?",Timestamp.class,id)).isEqualTo(first);
                    assertThat(text(id)).isEqualTo("末文");
                    assertThat(number("SELECT member_id FROM video_comment WHERE id=?",id)).isEqualTo(author);
                }
                db.update("UPDATE video_comment_request SET success_at=TIMESTAMP '2000-01-01 00:00:00' WHERE member_id=?",author);
            }
        }

        @Test
        @DisplayName("should return 404 without changes when a stranger operator or root author deletes a reply by another member or targets another video")
        void notAllowed() throws Exception {
            long parent = root();
            long reply = add(owner,video,parent);
            long foreign = add(author,other,null);
            send(stranger,delete(item(reply))).error(404,"VIDEO_COMMENT_NOT_FOUND");
            send(viewer,delete(item(reply))).error(404,"VIDEO_COMMENT_NOT_FOUND");
            send(author,delete(item(reply))).error(404,"VIDEO_COMMENT_NOT_FOUND");
            send(author,delete(item(foreign))).error(404,"VIDEO_COMMENT_NOT_FOUND");
            send(viewer,delete(item(parent))).error(404,"VIDEO_COMMENT_NOT_FOUND");
            assertThat(number("SELECT COUNT(*) FROM video_comment WHERE video_id IN (?,?) AND deleted_at IS NULL",video,other)).isEqualTo(3);
        }
    }

    @Nested
    class Storage {
        @Test
        @DisplayName("should enforce required values references and member key uniqueness while allowing multiple unkeyed successes when rows reach Oracle")
        void constraints() {
            String key = key();
            long id = service.create(video,author,new CreateComment("글",null,key)).id();
            fill(author,2);
            assertThat(successes()).isEqualTo(3);
            assertThatThrownBy(() -> db.update("""
                    INSERT INTO video_comment_request(member_id,video_id,processed_at,request_key,fingerprint,result_code)
                    VALUES(?,?,SYSTIMESTAMP,?,'hash','VIDEO_COMMENT_NOT_FOUND')
                    """,author,video,key)).isInstanceOf(DataIntegrityViolationException.class)
                    .hasStackTraceContaining("UK_VIDEO_COMMENT_REQUEST");
            for (String column : List.of("video_id","member_id","body","created_at","version")) {
                assertThatThrownBy(() -> db.update("UPDATE video_comment SET "+column+"=NULL WHERE id=?",id))
                        .isInstanceOf(UncategorizedSQLException.class).hasStackTraceContaining("ORA-01407");
            }
            for (String column : List.of("video_id","parent_id","member_id")) {
                assertThatThrownBy(() -> db.update("UPDATE video_comment SET "+column+"=-1 WHERE id=?",id))
                        .isInstanceOf(DataIntegrityViolationException.class).hasStackTraceContaining("ORA-02291");
            }
            assertThatThrownBy(() -> db.update("UPDATE video_comment_request SET member_id=NULL WHERE member_id=?",author))
                    .isInstanceOf(UncategorizedSQLException.class).hasStackTraceContaining("ORA-01407");
            for (String column : List.of("video_id","member_id","comment_id")) {
                assertThatThrownBy(() -> db.update("UPDATE video_comment_request SET "+column+"=-1 WHERE member_id=?",author))
                        .isInstanceOf(DataIntegrityViolationException.class).hasStackTraceContaining("ORA-02291");
            }
        }

        @Test
        @DisplayName("should purge expired counts at sixty seconds and denials at twenty four hours in hourly batches of one thousand when live registrations and younger rows coexist")
        void expiry() throws Exception {
            root();
            Instant now = comments.now();
            db.update("""
                    INSERT INTO video_comment_request(member_id,video_id,success_at)
                    SELECT ?,?,? FROM dual CONNECT BY LEVEL<=1001
                    """,author,video,Timestamp.from(now.minusSeconds(60)));
            var mapper = mock(VideoCommentMapper.class, delegatesTo(comments));
            doReturn(now).when(mapper).now();
            var job = new VideoCommentCleanup(mapper);
            var scheduled = VideoCommentCleanup.class.getDeclaredMethod("sweep").getAnnotation(Scheduled.class);
            assertThat(scheduled.timeUnit().toHours(scheduled.fixedDelay())).isOne();
            assertThat(scheduled.timeUnit().toSeconds(scheduled.fixedDelay())).isEqualTo(3600);
            job.sweep();
            assertThat(requests()).isOne();
            verify(mapper,atLeast(2)).purgeExpired(now);
            db.update("UPDATE video_comment_request SET success_at=? WHERE member_id=?",Timestamp.from(now.minusSeconds(86400)),author);
            for (int microseconds : List.of(0,1)) {
                db.update("INSERT INTO video_comment_request(member_id,video_id,success_at) VALUES(?,?,?)",
                        author,video,Timestamp.from(now.minusSeconds(60).plusNanos(microseconds*1000L)));
                db.update("""
                        INSERT INTO video_comment_request(member_id,video_id,processed_at,request_key,fingerprint,result_code)
                        VALUES(?,?,?,?,'hash','VIDEO_COMMENT_NOT_FOUND')
                        """,author,video,Timestamp.from(now.minusSeconds(86400).plusNanos(microseconds*1000L)),key());
            }
            assertThat(comments.purgeExpired(now)).isEqualTo(2);
            assertThat(requests()).isEqualTo(3);
            assertThat(successes()).isEqualTo(2);
            assertThat(comments.purgeExpired(now.plusNanos(1000))).isEqualTo(2);
            assertThat(requests()).isOne();
            assertThat(successes()).isOne();
        }
    }

    private List<Response> race(List<Callable<Response>> actions) throws Exception {
        long start = System.nanoTime();
        var ready = new CountDownLatch(actions.size());
        var go = new CountDownLatch(1);
        try (var pool = Executors.newFixedThreadPool(actions.size())) {
            var pending = actions.stream().map(action -> pool.submit(() -> {
                ready.countDown();
                if (!go.await(10,TimeUnit.SECONDS)) throw new TimeoutException();
                return action.call();
            })).toList();
            assertThat(ready.await(10,TimeUnit.SECONDS)).isTrue();
            go.countDown();
            List<Response> results = new ArrayList<>();
            for (var call : pending) results.add(call.get(30,TimeUnit.SECONDS));
            System.out.printf("race %s rows=%d successes=%d elapsedMs=%d%n", results.stream().map(Response::status).toList(),
                    posts(),successes(),(System.nanoTime()-start)/1_000_000);
            return results;
        }
    }

    // 먼저 시작한 요청이 커밋되기 전 두 번째 요청이 도착하게 한다.
    private Response overlap(Runnable first, Callable<Response> next) throws Exception {
        long start = System.nanoTime();
        var ready = new CountDownLatch(1);
        try (var pool = Executors.newSingleThreadExecutor()) {
            var pending = tx.execute(status -> {
                first.run();
                var second = pool.submit(() -> {
                    ready.countDown();
                    return next.call();
                });
                try {
                    assertThat(ready.await(10,TimeUnit.SECONDS)).isTrue();
                    second.get(500,TimeUnit.MILLISECONDS);
                } catch (TimeoutException waitingOnFirst) {
                    // 첫 요청이 확정된 후 아래에서 두 번째 결과를 검사한다.
                } catch (Exception ex) {
                    throw new AssertionError(ex);
                }
                return second;
            });
            Response result = pending.get(10,TimeUnit.SECONDS);
            System.out.printf("overlap status=%d rows=%d successes=%d elapsedMs=%d%n",result.status(),posts(),
                    successes(),(System.nanoTime()-start)/1_000_000);
            return result;
        }
    }

    @Nested
    class ConcurrentChanges {
        @Test
        @DisplayName("should return the same 201 id twice with one post and one success when two apps concurrently submit one key")
        void duplicate() throws Exception {
            String key = key();
            var second = secondApp();
            var results = race(List.of(() -> send(author,submit(video,null,"한번",key)),
                    () -> send(second,author,submit(video,null,"한번",key))));
            var first = results.getFirst().expect(201);
            assertThat(first.required("id").longValue()).isPositive();
            assertThat(results.getLast().expect(201)).isEqualTo(first);
            assertThat(posts()).isOne();
            assertThat(successes()).isOne();
            assertThat(requests()).isOne();
        }

        @Test
        @DisplayName("should commit five changes and reject one with 429 when two apps race six roots replies and edits across videos")
        void six() throws Exception {
            long first = root();
            long second = add(author,other,null);
            db.update("UPDATE video_comment_request SET success_at=TIMESTAMP '2000-01-01 00:00:00' WHERE member_id=?",author);
            var app = secondApp();
            var results = race(List.of(
                    () -> send(author,submit(video,null,"원글",key())),
                    () -> send(author,submit(video,first,"답글",key())),
                    () -> send(author,edit(first,"수정",1L)),
                    () -> send(app,author,submit(other,null,"원글",key())),
                    () -> send(app,author,submit(other,second,"답글",key())),
                    () -> send(app,author,patch(path(other)+"/"+second).content("{\"body\":\"수정\",\"version\":1}"))));
            assertThat(results.stream().filter(result -> result.status()==429).toList()).singleElement()
                    .satisfies(result -> result.error(429,"VIDEO_COMMENT_RATE_LIMITED"));
            assertThat(results.stream().filter(result -> result.status()==201 || result.status()==204).count()).isEqualTo(5);
            assertThat(number("SELECT SUM(version) FROM video_comment WHERE member_id=?",author)).isEqualTo(7);
            assertThat(successes()).isEqualTo(7);
            assertThat(comments.countSuccesses(author, comments.now())).isEqualTo(5);
        }

        @Test
        @DisplayName("should commit one edit and return one 409 without text or author when two windows race the same version")
        void twoWindows() throws Exception {
            long id = root();
            var app = secondApp();
            var results = race(List.of(() -> send(author,edit(id,"첫째",1L)),
                    () -> send(app,author,edit(id,"둘째",1L))));
            assertThat(results).extracting(Response::status).containsExactlyInAnyOrder(204,409);
            var conflict = results.stream().filter(result -> result.status()==409).findFirst().orElseThrow();
            conflict.error(409,"VIDEO_COMMENT_CONFLICT");
            hidden(conflict.body());
            assertThat(text(id)).isEqualTo(results.getFirst().status()==204 ? "첫째" : "둘째");
            assertThat(number("SELECT version FROM video_comment WHERE id=?",id)).isEqualTo(2);
            assertThat(successes()).isEqualTo(2);
        }

        @Test
        @DisplayName("should never revive or disclose a removed post when an edit races deletion in either order")
        void editAndRemove() throws Exception {
            var app = secondApp();
            long removed = root();
            var result = overlap(() -> service.delete(video,owner,removed),
                    () -> send(app,author,edit(removed,"시도",1L)));
            result.error(404,"VIDEO_COMMENT_NOT_FOUND");
            hidden(result.body());
            long edited = root();
            overlap(() -> service.edit(video,author,new EditComment(edited,"末文",1)),
                    () -> send(app,owner,delete(item(edited)))).expect(204);
            assertThat(text(removed)).isEqualTo("원문");
            assertThat(text(edited)).isEqualTo("末文");
            for (long id : List.of(removed,edited)) {
                hidden(send(author,get(item(id))).expect(404));
            }
            assertThat(ids(page(video,author,null,null))).isEmpty();
        }

        @Test
        @DisplayName("should keep a masked root with its reply when the reply commits before concurrent root deletion")
        void replyFirst() throws Exception {
            long parent = root();
            var app = secondApp();
            overlap(() -> add(viewer,video,parent), () -> send(app,owner,delete(item(parent)))).expect(204);
            var row = page(video,author,null,null).at("/items/0");
            assertThat(row).isEqualTo(json.readTree("{\"id\":"+parent+",\"deleted\":true,\"hasReplies\":true}"));
            assertThat(ids(page(video,author,parent,null))).hasSize(1);
        }

        @Test
        @DisplayName("should return 409 without counting a reply when root deletion commits first during concurrent registration")
        void removalFirst() throws Exception {
            long parent = add(owner,video,null);
            var app = secondApp();
            var result = overlap(() -> service.delete(video,owner,parent),
                    () -> send(app,author,submit(video,parent,"답글",key())));
            result.error(409,"VIDEO_COMMENT_PARENT_DELETED");
            assertThat(result.body().path("message").asText()).isEqualTo("삭제된 댓글에는 답글을 쓸 수 없습니다");
            assertThat(posts()).isZero();
            assertThat(successes()).isZero();
            assertThat(requests()).isOne();
        }

        @Test
        @DisplayName("should purge visible and deleted threads and linked requests while retaining only recent member success times when direct video deletion races a write")
        void direct() throws Exception { removeVideo(false); }

        @Test
        @DisplayName("should leave no threads or linked requests and retain recent counts when quota eviction races a replay write")
        void eviction() throws Exception { removeVideo(true); }

        private void removeVideo(boolean quota) throws Exception {
            long parent = root();
            long reply = add(author,video,parent);
            add(author,video,parent);
            service.delete(video,author,reply);
            service.delete(video,owner,parent);
            send(author,submit(video,parent,"거절",key())).expect(409);
            service.edit(video,author,new EditComment(
                    number("SELECT MAX(id) FROM video_comment WHERE video_id=?",video),"변경",1));
            var app = secondApp();
            var result = overlap(() -> assertThat(quota ? videos.evict(video,Instant.now())
                    : videos.deleteVideo(video,Instant.now())).isOne(),
                    () -> send(app,author,submit(video,null,"경합",key())));
            result.error(404,"VIDEO_NOT_FOUND");
            db.update("UPDATE video SET claim_token='test',attempts=1 WHERE id=?", video);
            var claim = new Claim(video,"test",Instant.now().plusSeconds(300));
            cleanup.delete(claim,videos.deletion(claim).orElseThrow());
            assertThat(number("SELECT COUNT(*) FROM video WHERE id=?",video)).isZero();
            assertThat(number("SELECT COUNT(*) FROM video_comment WHERE video_id=?",video)).isZero();
            assertThat(number("SELECT COUNT(*) FROM video_comment_request WHERE video_id=?",video)).isZero();
            assertThat(requests()).isEqualTo(4);
            assertThat(number("""
                    SELECT COUNT(*) FROM video_comment_request WHERE member_id=? AND success_at IS NOT NULL
                    AND video_id IS NULL AND processed_at IS NULL AND request_key IS NULL AND fingerprint IS NULL
                    AND result_code IS NULL AND comment_id IS NULL AND restriction_end IS NULL
                    """,author)).isEqualTo(4);
            send(author,submit(other,null,"다섯째",key())).expect(201);
            send(author,submit(other,null,"여섯째",key())).expect(429);
        }

        @Test
        @DisplayName("should wait and commit after a short member lock and return 503 without writes when that lock outlasts five seconds")
        void memberLock() throws Exception {
            Runnable lock = () -> number("SELECT id FROM member WHERE id=? FOR UPDATE",author);
            Callable<Response> create = () -> send(author,submit(video,null,"등록",key()));
            assertLockTimeout(lock,create);
            assertThat(posts()).isZero();
            assertThat(requests()).isZero();
            overlap(lock,create).expect(201);
            assertThat(posts()).isOne();
            assertThat(successes()).isOne();
        }

        @Test
        @DisplayName("should wait and commit after a short video lock and return 503 without writes when that lock outlasts five seconds")
        void videoLock() throws Exception {
            long id = root();
            Runnable lock = () -> number("SELECT id FROM video WHERE id=? FOR UPDATE",video);
            Callable<Response> update = () -> send(author,edit(id,"수정",1L));
            assertLockTimeout(lock,update);
            assertThat(text(id)).isEqualTo("원문");
            assertThat(requests()).isOne();
            overlap(lock,update).expect(204);
            assertThat(text(id)).isEqualTo("수정");
            assertThat(successes()).isEqualTo(2);
        }

        private void assertLockTimeout(Runnable lock, Callable<Response> request) {
            try (var pool = Executors.newSingleThreadExecutor()) {
                tx.executeWithoutResult(status -> {
                    lock.run();
                    long start = System.nanoTime();
                    try {
                        pool.submit(request).get(9,TimeUnit.SECONDS).error(503,"SERVICE_UNAVAILABLE");
                    } catch (Exception ex) {
                        throw new AssertionError(ex);
                    }
                    assertThat(Duration.ofNanos(System.nanoTime()-start).toMillis()).isBetween(4400L,8900L);
                });
            }
        }

        @Test
        @DisplayName("should return 503 with no changes or request records when member or video lock waits time out on create or edit")
        void timeout() throws Exception {
            long id = root();
            try (var pool = Executors.newFixedThreadPool(2)) {
                tx.executeWithoutResult(status -> {
                    number("SELECT id FROM member WHERE id=? FOR UPDATE",author);
                    number("SELECT id FROM video WHERE id=? FOR UPDATE",video);
                    long start = System.nanoTime();
                    Future<Response> submit = pool.submit(() -> send(author,submit(other,null,"글",key())));
                    Future<Response> change = pool.submit(() -> send(owner,edit(id,"글",1L)));
                    try {
                        submit.get(9,TimeUnit.SECONDS).error(503,"SERVICE_UNAVAILABLE");
                        change.get(9,TimeUnit.SECONDS).error(503,"SERVICE_UNAVAILABLE");
                        assertThat(Duration.ofNanos(System.nanoTime()-start).toMillis()).isBetween(4400L,8900L);
                    } catch (Exception ex) {
                        throw new AssertionError(ex);
                    }
                });
            }
            assertThat(text(id)).isEqualTo("원문");
            assertThat(posts()).isOne();
            assertThat(requests()).isOne();
        }
    }
}
