package com.livestream.community;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.AdditionalAnswers.delegatesTo;
import static org.mockito.Mockito.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.livestream.TestcontainersConfiguration;
import com.livestream.UniqueSuffix;
import com.livestream.channel.StudioTerms;
import com.livestream.channel.StudioTermsService;
import com.livestream.chat.ActiveRestriction;
import com.livestream.chat.ChatRestrictionService;
import com.livestream.common.error.BusinessException;
import com.livestream.common.error.ErrorCode;
import com.livestream.member.LoginMember;
import com.livestream.member.Role;
import java.nio.charset.StandardCharsets;
import java.sql.Timestamp;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.stream.*;
import org.junit.jupiter.api.*;
import org.mybatis.spring.SqlSessionFactoryBean;
import org.mybatis.spring.SqlSessionTemplate;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.core.io.ClassPathResource;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.transaction.support.TransactionTemplate;

@SpringBootTest
@AutoConfigureMockMvc
@Import(TestcontainersConfiguration.class)
class CommunityPostIntegrationTest {
    @Autowired JdbcTemplate db;
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired CommunityPostService service;
    @Autowired CommunityPostMapper mapper;
    @Autowired CommunityRequestCleanup cleaner;
    @Autowired ChatRestrictionService restrictions;
    @Autowired StudioTermsService terms;
    @Autowired TransactionTemplate tx;

    private final List<Long> members = new ArrayList<>();
    private long owner, viewer, other, channel, second;
    private PostActor author;
    private static final String STUDIO = "/api/studio/posts";
    private static final String POSTS = "/api/posts/";
    private static final String NEWS = "/api/me/following/posts";
    private static final String NOT_FOUND = "COMMUNITY_POST_NOT_FOUND";
    private static final String DENIED = "이 채널에서 활동이 제한되었습니다";

    @BeforeEach
    void setup() {
        owner = member("STREAMER");
        viewer = member("MEMBER");
        other = member("STREAMER");
        channel = channel(owner);
        second = channel(other);
        author = new PostActor(owner, Role.STREAMER);
        terms.agree(owner, EnumSet.allOf(StudioTerms.class));
    }

    @AfterEach
    void clean() {
        boolean installed = number("SELECT COUNT(*) FROM user_tables WHERE table_name='COMMUNITY_POST'") == 1;
        tx.executeWithoutResult(status -> {
            db.update("DELETE FROM chat_restriction WHERE channel_id=?", channel);
            db.update("DELETE FROM follow WHERE member_id IN (?,?)", viewer, owner);
            db.update("DELETE FROM category_follow WHERE member_id=?", viewer);
            db.update("DELETE FROM broadcast WHERE channel_id=?", second);
            db.update("DELETE FROM studio_terms_agreement WHERE member_id IN (?,?)", owner, other);
            if (installed) {
                db.update("DELETE FROM community_request WHERE member_id IN (?,?)", owner, other);
                db.update("DELETE FROM community_post_like WHERE post_id IN (SELECT id FROM community_post WHERE channel_id IN (?,?))", channel, second);
                db.update("DELETE FROM community_post WHERE channel_id IN (?,?)", channel, second);
            }
            for (long member : members) {
                db.update("DELETE FROM channel WHERE member_id=?", member);
                db.update("DELETE FROM member WHERE id=?", member);
            }
        });
    }

    private long number(String sql, Object... args) {
        return db.queryForObject(sql, Long.class, args);
    }

    private long member(String role) {
        String name = "글" + UniqueSuffix.next();
        db.update("INSERT INTO member(email,password_hash,nickname,role) VALUES(?,'x',?,?)", name + "@example.com", name, role);
        long id = number("SELECT id FROM member WHERE nickname=?", name);
        members.add(id);
        return id;
    }

    private long channel(long member) {
        db.update("INSERT INTO channel(member_id,name,title) VALUES(?,?,'제목')", member, "소식" + member);
        return number("SELECT id FROM channel WHERE member_id=?", member);
    }

    private String key() { return UUID.randomUUID().toString(); }
    private String path(long id) { return "/api/channels/" + id + "/posts"; }
    private long createPost() { return service.create(author, new CreatePost("원문", key())).id(); }
    private long successes() { return number("SELECT COUNT(success_at) FROM community_request WHERE member_id=?", owner); }
    private long rows() { return number("SELECT COUNT(*) FROM community_post WHERE channel_id=?", channel); }
    private long likes(long id) { return number("SELECT COUNT(*) FROM community_post_like WHERE post_id=?", id); }
    private void followChannel(long id) {
        db.update("INSERT INTO follow(member_id, channel_id, notify_since) VALUES(?,?,NULL)", viewer, id);
    }

    private void restrict(String until) {
        db.update("DELETE FROM chat_restriction WHERE channel_id=?", channel);
        db.update("""
                INSERT INTO chat_restriction(channel_id,member_id,reason,restricted_at,expires_at)
                VALUES(?,?,'비밀사유',SYS_EXTRACT_UTC(SYSTIMESTAMP),?)
                """, channel, viewer, until == null ? null : Timestamp.valueOf(until));
    }

    private MockHttpServletRequestBuilder submit(String body, String key) throws Exception {
        var request = post(STUDIO).content(json.writeValueAsBytes(new CommunityPostController.Post(body)));
        return key == null ? request : request.header("Idempotency-Key", key);
    }

    private MockHttpServletRequestBuilder change(long id, String body, Long version) throws Exception {
        return patch(STUDIO + "/" + id).content(json.writeValueAsBytes(new CommunityPostController.Edit(body, version)));
    }

    private record Response(int status, JsonNode body, String cache) {
        JsonNode expect(int expected) {
            assertThat(status).as(String.valueOf(body)).isEqualTo(expected);
            return body;
        }
        void error(int status, String code) {
            assertThat(expect(status).path("code").asText()).isEqualTo(code);
        }
    }

    private Response send(long member, MockHttpServletRequestBuilder request) throws Exception {
        Role role = member == owner || member == other ? Role.STREAMER : member == viewer ? Role.MEMBER : Role.OPERATOR;
        if (member != 0) {
            request.with(authentication(UsernamePasswordAuthenticationToken.authenticated(new LoginMember(member, role),
                    null, List.of(new SimpleGrantedAuthority("ROLE_" + role)))));
        }
        var result = mvc.perform(request.header("Origin", "http://localhost:8000").contentType("application/json"))
                .andReturn().getResponse();
        return new Response(result.getStatus(), json.readTree(result.getContentAsByteArray()), result.getHeader("Cache-Control"));
    }

    private void management(long member, int status, String code) throws Exception {
        for (var request : List.of(submit("글", key()), change(1, "글", 1L), delete(STUDIO + "/1"))) {
            send(member, request).error(status, code);
        }
    }

    @FunctionalInterface
    interface Task<T> { T run(int index) throws Exception; }

    private <T> List<T> race(int size, Task<T> task) throws Exception {
        var gate = new CyclicBarrier(size);
        try (var pool = Executors.newFixedThreadPool(size)) {
            var futures = IntStream.range(0, size).mapToObj(i -> pool.submit(() -> {
                gate.await(10, TimeUnit.SECONDS);
                return task.run(i);
            })).toList();
            var results = new ArrayList<T>();
            for (var future : futures) results.add(future.get(30, TimeUnit.SECONDS));
            return results;
        }
    }

    private CommunityPostMapper probe() {
        return mock(CommunityPostMapper.class, delegatesTo(mapper));
    }

    private CommunityPostService app(CommunityPostMapper queries) {
        return new CommunityPostService(queries, restrictions, tx);
    }

    private void unavailable(org.assertj.core.api.ThrowableAssert.ThrowingCallable action) {
        assertThatThrownBy(action).isInstanceOfSatisfying(BusinessException.class,
                ex -> assertThat(ex.getCode()).isEqualTo(ErrorCode.SERVICE_UNAVAILABLE));
    }

    private void invalid(long id, String text) throws Exception {
        send(owner, submit(text, key())).error(400, "INVALID_INPUT");
        send(owner, change(id, text, 1L)).error(400, "INVALID_INPUT");
        assertThat(service.detail(id, author).body()).isEqualTo("원문");
        assertThat(successes()).isOne();
    }

    private void saveBoth(String input, String expected) throws Exception {
        long id = send(owner, submit(input, key())).expect(201).required("id").longValue();
        assertThat(service.detail(id, author).body()).isEqualTo(expected);
        send(owner, change(id, "중간", 1L)).expect(204);
        send(owner, change(id, input, 2L)).expect(204);
        assertThat(service.detail(id, author).body()).isEqualTo(expected);
    }

    private List<Long> posts(int size) {
        var ids = new ArrayList<Long>();
        ids.add(createPost());
        for (int i = 1; i < size; i++) {
            db.update("INSERT INTO community_post(channel_id,body) VALUES(?,?)", channel, "글" + i);
            ids.add(number("SELECT MAX(id) FROM community_post WHERE channel_id=?", channel));
        }
        db.update("UPDATE community_post SET created_at=TIMESTAMP '2025-02-01 00:00:00 +00:00' WHERE channel_id=?", channel);
        return ids.reversed();
    }

    private List<Long> news() {
        return service.following(viewer).items().stream().map(FollowingPost::id).toList();
    }

    private CommunityPostService fixed(Instant now) {
        var queries = probe();
        doReturn(now).when(queries).now();
        return app(queries);
    }

    private void window(boolean expired) {
        for (int i = 0; i < 5; i++) service.delete(author, createPost());
        Instant first = db.queryForObject("SELECT MIN(success_at) FROM community_request WHERE member_id=?", OffsetDateTime.class, owner).toInstant();
        var app = fixed(first.plusSeconds(60).minusNanos(expired ? 0 : 1000));
        var input = new CreatePost("추가", key());
        if (expired) {
            assertThat(app.create(author, input).id()).isPositive();
            assertThat(rows()).isOne();
        } else {
            assertThatThrownBy(() -> app.create(author, input)).isInstanceOfSatisfying(BusinessException.class,
                    ex -> assertThat(ex.getCode().name()).isEqualTo("COMMUNITY_POST_RATE_LIMITED"));
            assertThat(rows()).isZero();
        }
    }

    private void denial(boolean expired) throws Exception {
        for (int i = 0; i < 5; i++) createPost();
        String key = key();
        send(owner, submit("글", key)).error(429, "COMMUNITY_POST_RATE_LIMITED");
        Instant at = db.queryForObject("SELECT processed_at FROM community_request WHERE member_id=? AND request_key=?", OffsetDateTime.class, owner, key).toInstant();
        var app = fixed(at.plusSeconds(86400).minusNanos(expired ? 0 : 1000));
        var input = new CreatePost("글", key);
        if (expired) {
            assertThat(app.create(author, input).id()).isPositive();
            assertThat(rows()).isEqualTo(6);
        } else {
            assertThatThrownBy(() -> app.create(author, input)).isInstanceOfSatisfying(BusinessException.class,
                    ex -> assertThat(ex.getCode().name()).isEqualTo("COMMUNITY_POST_RATE_LIMITED"));
            assertThat(rows()).isEqualTo(5);
        }
    }

    @Nested
    class ListTests {
        @Test
        @DisplayName("should return matching public items and detail with viewer permissions when an offline channel is read anonymously or by a member")
        void publicRead() throws Exception {
            long id = createPost();
            for (long actor : new long[]{0, viewer, owner}) {
                var item = send(actor, get(POSTS + id)).expect(200);
                assertThat(send(actor, get(path(channel))).expect(200).required("items").get(0)).isEqualTo(item);
                assertThat(item.required("body").asText()).isEqualTo("원문");
                assertThat(item.required("channelName").asText()).isEqualTo("소식" + owner);
                assertThat(item.required("canEdit").booleanValue()).isEqualTo(actor == owner);
                assertThat(item.required("canDelete").booleanValue()).isEqualTo(actor == owner);
                assertThat(item.required("version").longValue()).isOne();
                assertThat(item.required("commentCount").longValue()).isZero();
                assertThat(item.required("liked").booleanValue()).isFalse();
            }
        }

        @Test
        @DisplayName("should return twenty ordered posts and a null cursor when exactly twenty exist")
        void last() throws Exception {
            var ids = posts(20);
            var page = service.list(channel, null, null);
            assertThat(page.items()).extracting(PostItem::id).containsExactlyElementsOf(ids);
            assertThat(page.nextCursor()).isNull();
        }

        @Test
        @DisplayName("should return twenty then one without duplicates when tied dates among twenty one posts meet a new post and a deleted cursor row")
        void more() throws Exception {
            var ids = posts(21);
            var page = service.list(channel, null, null);
            assertThat(page.items()).extracting(PostItem::id).containsExactlyElementsOf(ids.subList(0, 20));
            assertThat(page.nextCursor()).isNotBlank();
            createPost();
            service.delete(author, ids.get(19));
            var last = service.list(channel, page.nextCursor(), null);
            assertThat(last.items()).extracting(PostItem::id).containsExactly(ids.getLast());
            assertThat(last.nextCursor()).isNull();
        }

        @Test
        @DisplayName("should return 400 when the cursor is malformed or belongs to another channel")
        void invalidCursor() throws Exception {
            posts(21);
            String cursor = service.list(channel, null, null).nextCursor();
            send(0, get(path(second)).param("cursor", cursor)).error(400, "INVALID_INPUT");
            send(0, get(path(channel)).param("cursor", "!bad")).error(400, "INVALID_INPUT");
        }
    }

    @Nested
    class CreateTests {
        @Test
        @DisplayName("should replay the denial without a server error when a latch pauses the duplicate before reading its result and cleanup runs across the twenty four hour boundary")
        void cleanupDuringReplay() throws Exception {
            for (int i = 0; i < 5; i++) createPost();
            var input = new CreatePost("글", key());
            send(owner, submit(input.body(), input.requestKey())).error(429, "COMMUNITY_POST_RATE_LIMITED");
            var expiry = mapper.now().plusSeconds(86400);
            var queries = probe();
            doAnswer(call -> {
                overlap(() -> mapper.purgeExpired(expiry));
                return mapper.prior(owner, input.requestKey());
            }).when(queries).prior(owner, input.requestKey());
            assertRateLimited(queries, input);
            assertThat(rows()).isEqualTo(5);
            assertThat(number("SELECT COUNT(*) FROM community_request WHERE member_id=? AND request_key=?",
                    owner, input.requestKey())).isZero();
        }

        @Test
        @DisplayName("should never record six successes within sixty seconds when a latch pauses the sixth write after reading database time and deletion clears the oldest timestamp just after expiry")
        void deletionDuringLimitCheck() throws Exception {
            long first = createPost();
            for (int i = 0; i < 4; i++) createPost();
            var expiry = db.queryForObject("SELECT success_at FROM community_request WHERE post_id=?",
                    OffsetDateTime.class, first).toInstant().plusSeconds(60);
            var queries = probe();
            doAnswer(call -> {
                Instant at = expiry.minusNanos(1000);
                overlap(() -> fixed(expiry).delete(author, first));
                return at;
            }).when(queries).now();
            assertRateLimited(queries, new CreatePost("여섯째", key()));
            assertThat(rows()).isEqualTo(4);
            assertThat(successes()).isEqualTo(4);
        }

        private final ExecutorService worker = Executors.newSingleThreadExecutor();
        private Future<?> competing;

        @AfterEach
        void stopWorker() {
            worker.close();
        }

        private void overlap(Runnable operation) throws Exception {
            var started = new CountDownLatch(1);
            competing = worker.submit(() -> {
                started.countDown();
                operation.run();
            });
            assertThat(started.await(5, TimeUnit.SECONDS)).isTrue();
            try {
                competing.get(500, TimeUnit.MILLISECONDS);
            } catch (TimeoutException waitingForCommit) {
                // 판정 중인 행을 잠근 경우 커밋 뒤에 완료를 확인한다.
            }
        }

        private void assertRateLimited(CommunityPostMapper queries, CreatePost input) throws Exception {
            assertThatThrownBy(() -> app(queries).create(author, input)).isInstanceOfSatisfying(BusinessException.class,
                    ex -> assertThat(ex.getCode()).isEqualTo(ErrorCode.COMMUNITY_POST_RATE_LIMITED));
            competing.get(10, TimeUnit.SECONDS);
        }

        @Test
        @DisplayName("should trim edges and normalize internal line breaks when saving and editing multiline text")
        void normalize() throws Exception {
            saveBoth("  오늘\r\n내일\r다음 주  ", "오늘\n내일\n다음 주");
        }

        @Test
        @DisplayName("should accept one visible character on create and edit when surrounded by whitespace")
        void minimum() throws Exception {
            saveBoth("  👩‍💻 ", "👩‍💻");
        }

        @Test
        @DisplayName("should return 201 with one id and store one post and success when concurrent submissions and a lost response retry share a key")
        void duplicate() throws Exception {
            String key = key();
            var ids = race(4, i -> send(owner, submit("글", key)).expect(201).required("id").longValue());
            long id = send(owner, submit("글", key)).expect(201).required("id").longValue();
            assertThat(id).isPositive();
            assertThat(ids).containsOnly(id);
            assertThat(rows()).isOne();
            assertThat(successes()).isOne();
            assertThatThrownBy(() -> db.update("INSERT INTO community_request(member_id,kind,request_key,result_code) VALUES(?,'POST',?,'DELETED')", owner, key))
                    .isInstanceOf(DataIntegrityViolationException.class).hasMessageContaining("UQ_COMMUNITY_REQUEST");
        }

        @Test
        @DisplayName("should return 404 even for changed valid text but 400 for blank or oversized text when replaying a deleted registration")
        void deletedKey() throws Exception {
            String key = key();
            long id = service.create(author, new CreatePost("첫 글", key)).id();
            service.delete(author, id);
            for (String body : List.of("첫 글", "변경")) send(owner, submit(body, key)).error(404, NOT_FOUND);
            for (String body : List.of(" ", "한".repeat(2001))) send(owner, submit(body, key)).error(400, "INVALID_INPUT");
            assertThat(rows()).isZero();
        }

        @Test
        @DisplayName("should allow five successes and return one 429 when two apps race six valid creates and edits for one member")
        void twoApps() throws Exception {
            var ids = posts(3);
            db.update("UPDATE community_request SET success_at=success_at-INTERVAL '1' DAY WHERE member_id=?", owner);
            var otherApp = app(mapper);
            var results = race(6, i -> {
                var node = i % 2 == 0 ? service : otherApp;
                try {
                    if (i < 3) node.edit(author, new EditPost(ids.get(i), "수정", 1));
                    else node.create(author, new CreatePost("신규", key()));
                    return "success";
                } catch (BusinessException e) {
                    assertThat(e.getCode().name()).isEqualTo("COMMUNITY_POST_RATE_LIMITED");
                    return "429";
                }
            });
            assertThat(results).containsExactlyInAnyOrder("success", "success", "success", "success", "success", "429");
            assertThat(successes()).isEqualTo(6);
            assertThat(number("SELECT COUNT(*) FROM community_post WHERE channel_id=? AND (version=2 OR DBMS_LOB.SUBSTR(body,10)='신규')", channel)).isEqualTo(5);
        }

        @Test
        @DisplayName("should reject a sixth write with 429 and keep the fifth success counted after deletion when its age is just under sixty seconds")
        void beforeMinute() throws Exception {
            window(false);
        }

        @Test
        @DisplayName("should allow the next write when a counted success is exactly sixty seconds old")
        void minute() throws Exception {
            window(true);
        }

        @Test
        @DisplayName("should replay 429 despite freed capacity when the denial is just under twenty four hours old")
        void beforeDay() throws Exception {
            denial(false);
        }

        @Test
        @DisplayName("should judge the same key anew before cleanup when the denial reaches twenty four hours")
        void day() throws Exception {
            denial(true);
        }

        @Test
        @DisplayName("should keep registrations independent when two members submit the same key")
        void differentMembers() throws Exception {
            var input = new CreatePost("제목", key());
            long first = service.create(author, input).id();
            long next = service.create(new PostActor(other, Role.STREAMER), input).id();
            assertThat(next).isNotEqualTo(first);
            assertThat(service.detail(next, null).channelId()).isEqualTo(second);
        }

        @Test
        @DisplayName("should replay the original id without another success when normalized input matches at the rate limit")
        void rateReplay() throws Exception {
            String key = key();
            long id = service.create(author, new CreatePost("처음\r\n내용", key)).id();
            for (int i = 0; i < 4; i++) createPost();
            assertThat(send(owner, submit(" 처음\n내용 ", key)).expect(201).required("id").longValue()).isEqualTo(id);
            assertThat(successes()).isEqualTo(5);
        }

        @Test
        @DisplayName("should reject with 400 on create and edit when trimmed text is empty or missing")
        void empty() throws Exception {
            long id = createPost();
            invalid(id, " \r\n ");
            invalid(id, null);
        }

        @Test
        @DisplayName("should reject with 400 without storing or counting a change on create and edit when the text has only invisible characters")
        void invisibleText() throws Exception {
            long id = createPost();
            for (String invisible : List.of("\u200b", "\u3164", "\u200b \u3164\n\ufe0f")) invalid(id, invisible);
            assertThat(rows()).isOne();
            assertThat(number("SELECT COUNT(*) FROM community_request WHERE member_id=?", owner)).isOne();
        }

        @Test
        @DisplayName("should keep invisible characters on create and edit when the text also has visible ones")
        void invisibleCharactersInVisibleText() throws Exception {
            saveBoth("\u200b👨\u200D👩\u200D👧\u200D👦\u3164", "\u200b👨\u200D👩\u200D👧\u200D👦\u3164");
        }

        @Test
        @DisplayName("should return 400 without writing when the registration key is missing or malformed")
        void invalidKey() throws Exception {
            send(owner, submit("글", null)).error(400, "INVALID_INPUT");
            send(owner, submit("글", "1-1-1-1-1")).error(400, "INVALID_INPUT");
            assertThat(rows()).isZero();
        }

        @Test
        @DisplayName("should reject changed text with 422 but create another post with a fresh key when a registration already succeeded")
        void changed() throws Exception {
            String key = key();
            long id = send(owner, submit("글", key)).expect(201).required("id").longValue();
            send(owner, submit("다른 글", key)).error(422, "COMMUNITY_POST_KEY_REUSED");
            assertThat(send(owner, submit("글", key())).expect(201).required("id").longValue()).isNotEqualTo(id);
            assertThat(rows()).isEqualTo(2);
        }

        @Test
        @DisplayName("should roll back post and request changes when recording success fails during creation or editing")
        void recordFailure() throws Exception {
            long id = createPost();
            var queries = probe();
            doThrow(new DataAccessResourceFailureException("failure")).when(queries)
                    .recordSuccess(anyLong(), anyLong(), nullable(String.class), any());
            var broken = app(queries);
            unavailable(() -> broken.create(author, new CreatePost("새 글", key())));
            unavailable(() -> broken.edit(author, new EditPost(id, "수정", 1)));
            assertThat(rows()).isOne();
            assertThat(number("SELECT COUNT(*) FROM community_request WHERE member_id=?", owner)).isOne();
            assertThat(service.detail(id, author).body()).isEqualTo("원문");
        }
    }

    @Nested
    class LikeTests {
        @Test
        @DisplayName("should reject a new like one database tick before restriction expiry and accept it exactly at expiry when the decision time is fixed")
        void expiryBoundary() throws Exception {
            long id = createPost();
            restrict("2030-01-01 00:00:00.000001");
            // 공유 매퍼를 바꾸지 않고 이 테스트에서만 DB 시각을 고정한다.
            var xml = new ClassPathResource("mapper/chat/ChatRestrictionMapper.xml")
                    .getContentAsString(StandardCharsets.UTF_8)
                    .replace("SYS_EXTRACT_UTC(SYSTIMESTAMP)", "TIMESTAMP '2030-01-01 00:00:00'");
            var factory = new SqlSessionFactoryBean();
            factory.setDataSource(db.getDataSource());
            factory.setMapperLocations(new ByteArrayResource(xml.getBytes(StandardCharsets.UTF_8)));
            var session = new SqlSessionTemplate(factory.getObject());
            var fixed = spy(restrictions);
            doAnswer(call -> Optional.ofNullable(session.<ActiveRestriction>selectOne(
                    "com.livestream.chat.ChatRestrictionMapper.findActive",
                    Map.of("channelId", channel, "memberId", viewer))))
                    .when(fixed).findActive(channel, viewer);
            var posts = new CommunityPostService(mapper, fixed, tx);

            assertThatThrownBy(() -> posts.like(viewer, id)).isInstanceOfSatisfying(BusinessException.class,
                    ex -> assertThat(ex.getCode()).isEqualTo(ErrorCode.CHANNEL_RESTRICTED));
            assertThat(likes(id)).isZero();
            restrict("2030-01-01 00:00:00");
            posts.like(viewer, id);
            assertThat(likes(id)).isOne();
            assertThat(service.detail(id, null).likeCount()).isOne();
        }

        @Test
        @DisplayName("should accept new likes when a restriction is lifted or expired or applies to another channel")
        void release() throws Exception {
            long id = createPost();
            long another = service.create(new PostActor(other, Role.STREAMER), new CreatePost("다른 글", key())).id();
            restrict(null);
            send(viewer, put(POSTS + another + "/like")).expect(204);
            db.update("DELETE FROM chat_restriction WHERE channel_id=?", channel);
            send(viewer, put(POSTS + id + "/like")).expect(204);
            send(viewer, delete(POSTS + id + "/like")).expect(204);
            restrict("2000-01-01 00:00:00");
            send(viewer, put(POSTS + id + "/like")).expect(204);
            assertThat(likes(id)).isOne();
            assertThat(likes(another)).isOne();
        }

        @Test
        @DisplayName("should return 204 each time and match list and detail counts to distinct rows when members repeat and race likes and cancellations")
        void concurrent() throws Exception {
            long id = createPost();
            String url = POSTS + id + "/like";
            race(6, i -> send(i < 4 ? viewer : other, put(url)).expect(204));
            assertThat(likes(id)).isEqualTo(2);
            assertThat(service.list(channel, null, author).items().getFirst().likeCount()).isEqualTo(2);
            assertThat(service.detail(id, new PostActor(viewer, Role.MEMBER)).liked()).isTrue();
            assertThatThrownBy(() -> db.update("INSERT INTO community_post_like(post_id,member_id) VALUES(?,?)", id, viewer))
                    .isInstanceOf(DataIntegrityViolationException.class).hasMessageContaining("PK_COMMUNITY_POST_LIKE");
            race(4, i -> send(viewer, delete(url)).expect(204));
            assertThat(likes(id)).isOne();
            assertThat(service.detail(id, author).likeCount()).isOne();
            assertThat(service.list(channel, null, null).items().getFirst().likeCount()).isOne();
            race(4, i -> send(viewer, i % 2 == 0 ? put(url) : delete(url)).expect(204));
            assertThat(likes(id)).isBetween(1L, 2L);
            assertThat(service.detail(id, author).likeCount()).isEqualTo(likes(id));
        }

        @Test
        @DisplayName("should return 403 with duration or permanent notice and no reason when adding a new like during a channel restriction")
        void blocked() throws Exception {
            long id = createPost();
            restrict("2099-03-04 05:06:00");
            var timed = send(viewer, put(POSTS + id + "/like"));
            timed.error(403, "CHANNEL_RESTRICTED");
            assertThat(timed.body().required("message").asText()).contains("3월 4일 14:06까지", DENIED);
            restrict(null);
            var permanent = send(viewer, put(POSTS + id + "/like"));
            permanent.error(403, "CHANNEL_RESTRICTED");
            assertThat(permanent.body().required("message").asText()).isEqualTo(DENIED);
            assertThat(timed.body().toString() + permanent.body()).doesNotContain("비밀사유");
            assertThat(likes(id)).isZero();
        }

        @Test
        @DisplayName("should roll back reaction and count together when the count update fails on like or cancellation")
        void countFailure() throws Exception {
            long id = createPost();
            var queries = probe();
            doReturn(0).when(queries).countLike(anyLong(), anyInt());
            var broken = app(queries);
            unavailable(() -> broken.like(viewer, id));
            assertThat(likes(id)).isZero();
            assertThat(service.detail(id, null).likeCount()).isZero();
            service.like(viewer, id);
            unavailable(() -> broken.unlike(viewer, id));
            assertThat(likes(id)).isOne();
            assertThat(service.detail(id, null).likeCount()).isOne();
        }

        @Test
        @DisplayName("should reject new likes with 503 but allow reads and cancellation when restriction lookup fails")
        void unavailableRestriction() throws Exception {
            long id = createPost();
            service.like(viewer, id);
            var unavailable = mock(ChatRestrictionService.class, invocation -> {
                throw new DataAccessResourceFailureException("restriction");
            });
            var broken = new CommunityPostService(mapper, unavailable, tx);
            assertThat(broken.detail(id, author).body()).isEqualTo("원문");
            assertThat(broken.list(channel, null, author).items()).hasSize(1);
            broken.unlike(viewer, id);
            unavailable(() -> broken.like(viewer, id));
            assertThat(likes(id)).isZero();
            assertThat(service.detail(id, null).likeCount()).isZero();
        }
    }

    @Nested
    class FollowingTests {
        @Test
        @DisplayName("should reflect additions and cancellations and exclude category only broadcasts and other accounts when follows change")
        void scope() throws Exception {
            long first = createPost();
            long next = service.create(new PostActor(other, Role.STREAMER), new CreatePost("다른 글", key())).id();
            db.update("INSERT INTO category_follow(member_id,category_id,created_at) VALUES(?,1,SYSTIMESTAMP)", viewer);
            db.update("UPDATE channel SET category_id=1 WHERE id=?", second);
            db.update("INSERT INTO broadcast(channel_id) VALUES(?)", second);
            db.update("INSERT INTO follow(member_id,channel_id) VALUES(?,?)", owner, second);
            assertThat(news()).isEmpty();
            followChannel(channel);
            assertThat(news()).containsExactly(first);
            followChannel(second);
            assertThat(news()).containsExactly(next, first);
            db.update("DELETE FROM follow WHERE member_id=? AND channel_id=?", viewer, channel);
            assertThat(news()).containsExactly(next);
        }

        @Test
        @DisplayName("should reflect edits and reaction counts then omit the deleted post when querying news again")
        void fresh() throws Exception {
            long id = createPost();
            followChannel(channel);
            assertThat(service.following(viewer).items().getFirst().preview()).isEqualTo("원문");
            service.edit(author, new EditPost(id, "변경", 1));
            service.like(viewer, id);
            assertThat(service.following(viewer).items()).extracting(FollowingPost::preview, FollowingPost::likeCount)
                    .containsExactly(tuple("변경", 1L));
            service.delete(author, id);
            assertThat(news()).isEmpty();
        }

        @Test
        @DisplayName("should match the detail identity channel time and counts and preserve short text when returning a liked post")
        void card() throws Exception {
            long id = createPost();
            followChannel(channel);
            service.like(viewer, id);
            var detail = service.detail(id, author);
            assertThat(service.following(viewer).items()).containsExactly(
                    new FollowingPost(id, channel, "소식" + owner, detail.createdAt(), "원문", 1, 0));
        }

        @Test
        @DisplayName("should include all ten from one offline muted channel beyond page one when its posts predate the follow")
        void deep() throws Exception {
            var ids = posts(10);
            followChannel(channel);
            db.update("UPDATE follow SET created_at=SYSTIMESTAMP-1 WHERE member_id=?", viewer);
            for (int i = 0; i < 20; i++) followChannel(channel(member("STREAMER")));
            assertThat(news()).containsExactlyElementsOf(ids);
        }

        @Test
        @DisplayName("should fetch only the newest ten by date and id in one query when eleven posts span followed channels with ties")
        void mixed() throws Exception {
            var ids = posts(10);
            long newest = service.create(new PostActor(other, Role.STREAMER), new CreatePost("새 글", key())).id();
            followChannel(channel);
            followChannel(second);
            var queries = probe();
            var posts = app(queries).following(viewer).items();
            assertThat(posts).extracting(FollowingPost::id).containsExactlyElementsOf(Stream.concat(Stream.of(newest), ids.stream().limit(9)).toList());
            assertThat(mockingDetails(queries).getInvocations()).hasSize(1);
        }

        @Test
        @DisplayName("should return the full preview when the post has exactly one hundred twenty visible characters")
        void complete() throws Exception {
            String text = "한".repeat(120);
            service.create(author, new CreatePost(text, key()));
            followChannel(channel);
            assertThat(service.following(viewer).items().getFirst().preview()).isEqualTo(text);
        }

        @Test
        @DisplayName("should preserve emoji and combining clusters at the cutoff when a liked post has one hundred twenty one visible characters")
        void preview() throws Exception {
            followChannel(channel);
            for (String cluster : List.of("👩‍💻", "é")) {
                String prefix = "글".repeat(119) + cluster;
                long id = service.create(author, new CreatePost(prefix + "끝", key())).id();
                service.like(viewer, id);
                assertThat(service.following(viewer).items().getFirst().preview()).isEqualTo(prefix);
            }
        }

        @Test
        @DisplayName("should return 401 when a guest requests following posts")
        void anonymous() throws Exception {
            send(0, get(NEWS)).error(401, "UNAUTHENTICATED");
        }
    }

    @Nested
    class EditTests {
        @Test
        @DisplayName("should preserve two thousand Korean characters on create and edit when the body reaches the limit")
        void maximum() throws Exception {
            saveBoth("한".repeat(2000), "한".repeat(2000));
        }

        @Test
        @DisplayName("should keep order and the first 204 edit and return 409 for the second when two windows save version one")
        void conflict() throws Exception {
            long id = createPost();
            long next = createPost();
            var original = service.detail(id, author);
            send(owner, change(id, "첫 수정", 1L)).expect(204);
            send(owner, change(id, "둘째 수정", 1L)).error(409, "COMMUNITY_POST_CONFLICT");
            var result = service.list(channel, null, author).items();
            assertThat(result).extracting(PostItem::id).containsExactly(next, id);
            assertThat(result.getLast().body()).isEqualTo("첫 수정");
            assertThat(result.getLast().version()).isEqualTo(2);
            assertThat(result.getLast().createdAt()).isEqualTo(original.createdAt());
            assertThat(result.getLast().editedAt()).isNotNull();
            assertThat(successes()).isEqualTo(3);
        }

        @Test
        @DisplayName("should preserve version and edit time and accept the pending edit when likes change during editing")
        void likes() throws Exception {
            long id = createPost();
            service.edit(author, new EditPost(id, "수정", 1));
            var before = service.detail(id, author);
            service.like(viewer, id);
            var after = service.detail(id, author);
            assertThat(after.version()).isEqualTo(2);
            assertThat(after.editedAt()).isEqualTo(before.editedAt());
            send(owner, change(id, "재수정", 2L)).expect(204);
            assertThat(service.detail(id, author).likeCount()).isOne();
        }

        @Test
        @DisplayName("should return 404 and preserve the post when another streamer edits or deletes it")
        void foreign() throws Exception {
            long id = createPost();
            terms.agree(other, EnumSet.allOf(StudioTerms.class));
            send(other, change(id, "변경", 1L)).error(404, NOT_FOUND);
            send(other, delete(STUDIO + "/" + id)).error(404, NOT_FOUND);
            assertThat(service.detail(id, null).body()).isEqualTo("원문");
        }

        @Test
        @DisplayName("should reject with 400 on create and edit when text has two thousand and one visible characters")
        void oversized() throws Exception {
            invalid(createPost(), "글".repeat(2001));
        }

        @Test
        @DisplayName("should return 503 without partial changes when a member or post lock times out")
        void timeout() throws Exception {
            long id = createPost();
            for (String sql : List.of("SELECT id FROM member WHERE id=? FOR UPDATE", "SELECT id FROM community_post WHERE id=? FOR UPDATE")) {
                var locked = new CountDownLatch(1);
                var release = new CountDownLatch(1);
                var blocker = CompletableFuture.runAsync(() -> tx.executeWithoutResult(status -> {
                    number(sql, sql.contains("member") ? owner : id);
                    locked.countDown();
                    try {
                        assertThat(release.await(15, TimeUnit.SECONDS)).isTrue();
                    } catch (InterruptedException e) {
                        throw new AssertionError(e);
                    }
                }));
                try {
                    assertThat(locked.await(5, TimeUnit.SECONDS)).isTrue();
                    send(owner, change(id, "수정", 1L)).error(503, "SERVICE_UNAVAILABLE");
                } finally {
                    release.countDown();
                    blocker.get(5, TimeUnit.SECONDS);
                }
                assertThat(service.detail(id, null).body()).isEqualTo("원문");
                assertThat(successes()).isOne();
            }
        }

        @Test
        @DisplayName("should reject missing and nonpositive versions with 400 when editing a post")
        void invalidVersion() throws Exception {
            long id = createPost();
            for (Long version : Arrays.asList(null, 0L, -1L)) send(owner, change(id, "글", version)).error(400, "INVALID_INPUT");
            assertThat(service.detail(id, null).body()).isEqualTo("원문");
        }
    }

    @Nested
    class UnlikeTests {
        @Test
        @DisplayName("should return 204 for repeated likes and cancellation when a restriction starts after liking")
        void restricted() throws Exception {
            long id = createPost();
            String path = POSTS + id + "/like";
            send(viewer, put(path)).expect(204);
            restrict(null);
            send(viewer, put(path)).expect(204);
            assertThat(likes(id)).isOne();
            send(viewer, delete(path)).expect(204);
            send(viewer, delete(path)).expect(204);
            assertThat(likes(id)).isZero();
            assertThat(service.detail(id, null).likeCount()).isZero();
        }
    }

    @Nested
    class DeleteTests {
        @Test
        @DisplayName("should block a new like after existing likes are removed and return 404 after commit when deletion pauses before removing the post")
        void likeDuringDeletion() throws Exception {
            long id = createPost();
            service.like(other, id);
            assertThat(likes(id)).isOne();
            var queries = probe();
            var removed = new CountDownLatch(1);
            var resume = new CountDownLatch(1);
            var locking = new CountDownLatch(1);
            doAnswer(call -> {
                assertThat(likes(id)).isZero();
                removed.countDown();
                assertThat(resume.await(10, TimeUnit.SECONDS)).isTrue();
                return mapper.deletePost(id, owner);
            }).when(queries).deletePost(id, owner);
            doAnswer(call -> {
                locking.countDown();
                return mapper.lockPost(id, null);
            }).when(queries).lockPost(id, null);
            var posts = app(queries);
            try (var pool = Executors.newFixedThreadPool(2)) {
                var deletion = pool.submit(() -> posts.delete(author, id));
                Future<?> like;
                try {
                    assertThat(removed.await(5, TimeUnit.SECONDS)).isTrue();
                    like = pool.submit(() -> posts.like(viewer, id));
                    assertThat(locking.await(5, TimeUnit.SECONDS)).isTrue();
                    assertThatThrownBy(() -> like.get(500, TimeUnit.MILLISECONDS))
                            .isInstanceOf(TimeoutException.class);
                } finally {
                    resume.countDown();
                }
                deletion.get(5, TimeUnit.SECONDS);
                assertThatThrownBy(() -> like.get(5, TimeUnit.SECONDS))
                        .isInstanceOf(ExecutionException.class).cause().isInstanceOfSatisfying(BusinessException.class,
                                ex -> assertThat(ex.getCode()).isEqualTo(ErrorCode.COMMUNITY_POST_NOT_FOUND));
            }
            assertThat(rows()).isZero();
            assertThat(likes(id)).isZero();
        }

        @Test
        @DisplayName("should remove prior and racing likes and reject later edits and reactions with 404 when deletion races edits and likes")
        void concurrent() throws Exception {
            long id = createPost();
            service.like(other, id);
            String url = POSTS + id + "/like";
            var deleted = new CountDownLatch(1);
            var responses = race(4, i -> switch (i) {
                case 0 -> {
                    var response = send(owner, delete(STUDIO + "/" + id));
                    deleted.countDown();
                    yield response;
                }
                case 1 -> send(owner, change(id, "수정", 1L));
                case 3 -> {
                    assertThat(deleted.await(10, TimeUnit.SECONDS)).isTrue();
                    yield send(owner, change(id, "수정", 1L));
                }
                default -> send(viewer, put(url));
            });
            responses.getFirst().expect(204);
            responses.get(3).error(404, NOT_FOUND);
            assertThat(responses).extracting(Response::status).containsOnly(204, 404);
            assertThat(likes(id)).isZero();
            assertThat(rows()).isZero();
            send(owner, change(id, "수정", 1L)).error(404, NOT_FOUND);
            send(viewer, put(url)).error(404, NOT_FOUND);
            send(viewer, delete(url)).error(404, NOT_FOUND);
        }

        @Test
        @DisplayName("should omit deleted content from list and return 404 on detail and repeated delete when deletion succeeded")
        void removed() throws Exception {
            long id = createPost();
            send(owner, delete(STUDIO + "/" + id)).expect(204);
            send(owner, delete(STUDIO + "/" + id)).error(404, NOT_FOUND);
            send(0, get(POSTS + id)).error(404, NOT_FOUND);
            assertThat(service.list(channel, null, author).items()).isEmpty();
        }

        @Test
        @DisplayName("should restore requests likes and post when deletion fails midway")
        void failedDelete() throws Exception {
            var input = new CreatePost("원문", key());
            var post = service.create(author, input);
            service.like(viewer, post.id());
            var queries = probe();
            doThrow(new DataAccessResourceFailureException("failure")).when(queries).deletePost(post.id(), owner);
            unavailable(() -> app(queries).delete(author, post.id()));
            assertThat(service.create(author, input)).isEqualTo(post);
            assertThat(likes(post.id())).isOne();
            assertThat(service.detail(post.id(), null).likeCount()).isOne();
        }
    }

    @Nested
    class CleanupTests {
        @Test
        @DisplayName("should retain only the original key identity and deleted state and prevent recreation when deleted successes expire")
        void deleted() throws Exception {
            String key = key();
            long id = service.create(author, new CreatePost("글", key)).id();
            service.edit(author, new EditPost(id, "변경", 1));
            service.delete(author, id);
            assertThat(successes()).isEqualTo(2);
            db.update("UPDATE community_request SET success_at=success_at-INTERVAL '1' HOUR WHERE member_id=?", owner);
            cleaner.cleanup();
            assertThat(number("SELECT COUNT(*) FROM community_request WHERE member_id=?", owner)).isOne();
            assertThat(number("""
                    SELECT COUNT(*) FROM community_request WHERE member_id=? AND kind='POST' AND request_key=?
                    AND result_code='DELETED' AND fingerprint IS NULL AND post_id IS NULL AND success_at IS NULL
                    AND processed_at IS NULL AND restriction_end IS NULL AND comment_id IS NULL
                    """, owner, key)).isOne();
            send(owner, submit("글", key)).error(404, NOT_FOUND);
            assertThat(rows()).isZero();
        }

        @Test
        @DisplayName("should preserve live registration replay and clear only expired history when cleanup crosses a thousand rows")
        void batch() throws Exception {
            var input = new CreatePost("원본", key());
            var created = service.create(author, input);
            db.update("""
                    INSERT INTO community_request(member_id,kind,success_at)
                    SELECT ?,'POST', SYSTIMESTAMP-2 FROM dual CONNECT BY LEVEL <= 1001
                    """, owner);
            assertThat(successes()).isEqualTo(1002);
            cleaner.cleanup();
            assertThat(successes()).isOne();
            assertThat(service.create(author, input)).isEqualTo(created);
            assertThat(rows()).isOne();
        }
    }

    @Nested
    class CommunityPostControllerTests {
        @Test
        @DisplayName("should avoid shared caching of viewer state and news when responses vary by account")
        void privateRead() throws Exception {
            long id = createPost();
            followChannel(channel);
            for (String url : List.of(POSTS + id, path(channel), NEWS)) {
                var response = send(viewer, get(url));
                response.expect(200);
                assertThat(response.cache()).contains("no-store");
            }
        }

        @Test
        @DisplayName("should return 401 for all changes when signed out")
        void anonymous() throws Exception {
            management(0, 401, "UNAUTHENTICATED");
            send(0, put(POSTS + "1/like")).error(401, "UNAUTHENTICATED");
            send(0, delete(POSTS + "1/like")).error(401, "UNAUTHENTICATED");
        }

        @Test
        @DisplayName("should return 403 for all management calls when a member or operator tries them")
        void role() throws Exception {
            management(viewer, 403, "FORBIDDEN");
            management(member("OPERATOR"), 403, "FORBIDDEN");
        }

        @Test
        @DisplayName("should return 403 for all management calls when the streamer has not agreed")
        void terms() throws Exception {
            management(other, 403, "STUDIO_TERMS_NOT_AGREED");
        }
    }
}
