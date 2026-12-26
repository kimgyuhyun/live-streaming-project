package com.livestream.member;

import static com.livestream.member.SocialProvider.GOOGLE;
import static com.livestream.member.SocialProvider.KAKAO;
import static com.livestream.member.SocialProvider.NAVER;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.catchThrowable;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.livestream.TestcontainersConfiguration;
import com.livestream.UniqueSuffix;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.HttpHeaders;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.session.Session;
import org.springframework.session.SessionRepository;
import org.springframework.test.web.servlet.MockMvc;

// 진짜 Oracle·Redis와 보안 필터·Spring Session 필터를 모두 거친다. 회사만 가짜 서버(FakeSocialCompany)다.
// DB를 테스트끼리 같이 쓰므로 소셜 계정과 닉네임은 매번 새로 만든다
@SpringBootTest
@AutoConfigureMockMvc
@Import({TestcontainersConfiguration.class, SocialLoginIntegrationTest.FakeCompanyConfiguration.class})
class SocialLoginIntegrationTest {

    private static final FakeSocialCompany COMPANY = FakeSocialCompany.INSTANCE;
    private static final String PASSWORD = "abcd1234";
    private static final Duration SEVEN_DAYS = Duration.ofDays(7);

    @TestConfiguration
    static class FakeCompanyConfiguration {

        @Bean
        @Primary
        SocialClients fakeSocialClients() {
            return COMPANY.clients(GOOGLE, KAKAO, NAVER);
        }
    }

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private MemberService memberService;

    @Autowired
    private SessionRepository<? extends Session> sessionRepository;

    @Autowired
    private StringRedisTemplate redis;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    private SocialLoginBrowser newBrowser() {
        return new SocialLoginBrowser(mockMvc, objectMapper);
    }

    private static String newSubject() {
        return "subject-" + UniqueSuffix.next();
    }

    private static String newNickname() {
        return "소셜" + UniqueSuffix.next();
    }

    // 소셜 계정으로 가입한 회원의 id. 가입한 브라우저는 버린다
    private long linkedMember(String subject) throws Exception {
        SocialLoginBrowser browser = newBrowser();
        browser.goThrough(COMPANY, GOOGLE, subject);
        assertThat(browser.signUp(newNickname()).getStatus()).isEqualTo(200);
        return browser.memberId();
    }

    private Session sessionOf(SocialLoginBrowser browser) {
        return sessionRepository.findById(browser.sessionId());
    }

    private String codeIn(MockHttpServletResponse response) throws Exception {
        return objectMapper.readTree(response.getContentAsString()).path("code").asText();
    }

    private int membersNamed(String nickname) {
        return jdbcTemplate.queryForObject("SELECT COUNT(*) FROM member WHERE nickname = ?", Integer.class, nickname);
    }

    @Nested
    @DisplayName("GET /api/auth/social")
    class Options {

        @Test
        @DisplayName("should return the enabled providers and signupEnabled true when requested without login")
        void returnsOptions() throws Exception {
            MockHttpServletResponse response = newBrowser().send(get("/api/auth/social"));

            assertThat(response.getStatus()).isEqualTo(200);
            assertThat(objectMapper.readTree(response.getContentAsString()))
                    .isEqualTo(objectMapper.readTree("""
                            {"providers":["GOOGLE","KAKAO","NAVER"],"signupEnabled":true}"""));
        }
    }

    @Nested
    @DisplayName("POST /api/auth/social/{provider}/start")
    class Start {

        @Test
        @DisplayName("should return a url with scope openid, state, nonce, S256 challenge and the configured redirect uri when each of the three providers starts")
        void returnsAuthorizationUrl() throws Exception {
            for (SocialProvider provider : List.of(GOOGLE, KAKAO, NAVER)) {
                SocialLoginBrowser browser = newBrowser();

                String url = browser.urlIn(browser.start(provider));

                Map<String, String> params = SocialLoginBrowser.paramsOf(url);
                assertThat(url).startsWith(COMPANY.issuer(provider) + "/authorize?");
                assertThat(params).containsEntry("response_type", "code")
                        .containsEntry("client_id", FakeSocialCompany.CLIENT_ID)
                        .containsEntry("scope", "openid")
                        .containsEntry("code_challenge_method", "S256")
                        .containsEntry("redirect_uri",
                                "https://live.example/api/auth/social/" + provider.name().toLowerCase() + "/callback");
                assertThat(params.get("state")).hasSizeGreaterThanOrEqualTo(32);
                assertThat(params.get("nonce")).hasSizeGreaterThanOrEqualTo(32);
                assertThat(params.get("code_challenge")).hasSize(43);
            }
        }

        @Test
        @DisplayName("should return the same redirect uri when the request host is changed")
        void ignoresHost() throws Exception {
            SocialLoginBrowser browser = newBrowser();

            MockHttpServletResponse response = browser.send(SocialLoginBrowser.startRequest(GOOGLE)
                    .header(HttpHeaders.HOST, "evil.example")
                    .with(request -> {
                        request.setServerName("evil.example");
                        return request;
                    }));

            assertThat(response.getStatus()).isEqualTo(200);
            assertThat(SocialLoginBrowser.paramsOf(browser.urlIn(response)))
                    .containsEntry("redirect_uri", "https://live.example/api/auth/social/google/callback");
        }

        @Test
        @DisplayName("should issue a different state, nonce and challenge when started twice")
        void issuesNewValues() throws Exception {
            SocialLoginBrowser browser = newBrowser();

            Map<String, String> first = SocialLoginBrowser.paramsOf(browser.urlIn(browser.start(GOOGLE)));
            Map<String, String> second = SocialLoginBrowser.paramsOf(browser.urlIn(browser.start(GOOGLE)));

            for (String name : List.of("state", "nonce", "code_challenge")) {
                assertThat(second.get(name)).isNotBlank().isNotEqualTo(first.get(name));
            }
        }

        @Test
        @DisplayName("should limit the session to 10 minutes idle and its redis key to 15 minutes when a visitor starts without login")
        void shortensAnonymousSession() throws Exception {
            SocialLoginBrowser browser = newBrowser();

            browser.start(GOOGLE);

            assertThat(sessionOf(browser).getMaxInactiveInterval()).isEqualTo(Duration.ofMinutes(10));
            assertThat(redis.getExpire("spring:session:sessions:" + browser.sessionId())).isBetween(1L, 900L);
        }

        @Test
        @DisplayName("should keep the 7 day idle timeout when a logged in member starts")
        void keepsMemberSession() throws Exception {
            SocialLoginBrowser browser = newBrowser();
            String email = "s" + UniqueSuffix.next() + "@example.com";
            memberService.signUp(new SignUpRequest(email, PASSWORD, newNickname()));
            browser.logInByEmail(email, PASSWORD);

            browser.start(GOOGLE);

            assertThat(sessionOf(browser).getMaxInactiveInterval()).isEqualTo(SEVEN_DAYS);
        }

        @Test
        @DisplayName("should return 404 SOCIAL_PROVIDER_NOT_FOUND when the provider is unknown")
        void rejectsUnknownProvider() throws Exception {
            MockHttpServletResponse response = newBrowser().send(post("/api/auth/social/github/start")
                    .header(HttpHeaders.ORIGIN, SocialLoginBrowser.ORIGIN));

            assertThat(response.getStatus()).isEqualTo(404);
            assertThat(codeIn(response)).isEqualTo("SOCIAL_PROVIDER_NOT_FOUND");
        }

        @Test
        @DisplayName("should return 403 FORBIDDEN_ORIGIN when the request comes from another origin")
        void rejectsOtherOrigin() throws Exception {
            MockHttpServletResponse response = newBrowser().send(post("/api/auth/social/google/start")
                    .header(HttpHeaders.ORIGIN, "http://evil.example"));

            assertThat(response.getStatus()).isEqualTo(403);
            assertThat(codeIn(response)).isEqualTo("FORBIDDEN_ORIGIN");
        }
    }

    @Nested
    @DisplayName("GET /api/auth/social/{provider}/callback")
    @ExtendWith(OutputCaptureExtension.class)
    class Callback {

        @Test
        @DisplayName("should redirect to /signup/social and stay logged out when an unknown social account returns")
        void sendsUnknownAccountToNickname() throws Exception {
            SocialLoginBrowser browser = newBrowser();

            assertThat(browser.goThrough(COMPANY, KAKAO, newSubject())).isEqualTo("/signup/social");
            assertThat(browser.me().getStatus()).isEqualTo(401);
        }

        @Test
        @DisplayName("should redirect to / and log in as the linked member when a linked social account returns")
        void logsInLinkedMember() throws Exception {
            String subject = newSubject();
            long memberId = linkedMember(subject);
            SocialLoginBrowser browser = newBrowser();

            assertThat(browser.goThrough(COMPANY, GOOGLE, subject)).isEqualTo("/");
            assertThat(browser.memberId()).isEqualTo(memberId);
        }

        @Test
        @DisplayName("should change the session id and set the idle timeout to 7 days when a linked social account logs in")
        void changesSessionIdOnLogin() throws Exception {
            String subject = newSubject();
            linkedMember(subject);
            SocialLoginBrowser browser = newBrowser();
            browser.start(GOOGLE);
            String before = browser.sessionId();

            browser.comeBack(GOOGLE, COMPANY.approve(GOOGLE, subject, browser.nonce()));

            assertThat(browser.sessionId()).isNotEqualTo(before);
            assertThat(sessionRepository.findById(before)).isNull();
            assertThat(sessionOf(browser).getMaxInactiveInterval()).isEqualTo(SEVEN_DAYS);
        }

        @Test
        @DisplayName("should change the session id when an unknown social account returns")
        void changesSessionIdWhileWaiting() throws Exception {
            SocialLoginBrowser browser = newBrowser();
            browser.start(GOOGLE);
            String before = browser.sessionId();

            browser.comeBack(GOOGLE, COMPANY.approve(GOOGLE, newSubject(), browser.nonce()));

            assertThat(browser.sessionId()).isNotEqualTo(before);
            assertThat(sessionRepository.findById(before)).isNull();
        }

        @Test
        @DisplayName("should redirect to /login?social=expired and let the pending login finish when the state differs")
        void keepsPendingWhenStateDiffers() throws Exception {
            SocialLoginBrowser browser = newBrowser();
            browser.start(GOOGLE);
            String code = COMPANY.approve(GOOGLE, newSubject(), browser.nonce());

            assertThat(browser.comeBack(GOOGLE, "other-state", code, null)).isEqualTo("/login?social=expired");
            assertThat(browser.comeBack(GOOGLE, code)).isEqualTo("/signup/social");
        }

        @Test
        @DisplayName("should redirect to /login?social=expired and let the pending login finish when the state is missing")
        void keepsPendingWhenStateMissing() throws Exception {
            SocialLoginBrowser browser = newBrowser();
            browser.start(GOOGLE);
            String code = COMPANY.approve(GOOGLE, newSubject(), browser.nonce());

            assertThat(browser.comeBack(GOOGLE, null, code, null)).isEqualTo("/login?social=expired");
            assertThat(browser.comeBack(GOOGLE, code)).isEqualTo("/signup/social");
        }

        @Test
        @DisplayName("should redirect to /login?social=expired and let the pending login finish when another provider returns")
        void keepsPendingWhenProviderDiffers() throws Exception {
            SocialLoginBrowser browser = newBrowser();
            browser.start(GOOGLE);
            String code = COMPANY.approve(GOOGLE, newSubject(), browser.nonce());

            assertThat(browser.comeBack(KAKAO, code)).isEqualTo("/login?social=expired");
            assertThat(browser.comeBack(GOOGLE, code)).isEqualTo("/signup/social");
        }

        @Test
        @DisplayName("should redirect to /me/profile?social=expired when a finished return is opened again after login")
        void sendsMemberToProfileWhenReopened() throws Exception {
            String subject = newSubject();
            linkedMember(subject);
            SocialLoginBrowser browser = newBrowser();
            browser.start(GOOGLE);
            String code = COMPANY.approve(GOOGLE, subject, browser.nonce());
            assertThat(browser.comeBack(GOOGLE, code)).isEqualTo("/");

            assertThat(browser.comeBack(GOOGLE, code)).isEqualTo("/me/profile?social=expired");
        }

        @Test
        @DisplayName("should redirect to /login?social=expired when a visitor returns without a pending login")
        void sendsVisitorToLoginWithoutPending() throws Exception {
            assertThat(newBrowser().comeBack(GOOGLE, "some-state", "some-code", null)).isEqualTo("/login?social=expired");
        }

        @Test
        @DisplayName("should keep the browser able to log in when the same state returns with a new code while the first return is held at the company token endpoint and the first one finishes first")
        void survivesRepeatedReturn() throws Exception {
            String email = "r" + UniqueSuffix.next() + "@example.com";
            memberService.signUp(new SignUpRequest(email, PASSWORD, newNickname()));
            String subject = newSubject();
            linkedMember(subject);
            SocialLoginBrowser browser = newBrowser();
            browser.start(GOOGLE);
            SocialLoginBrowser abandoned = browser.abandonedRequest();
            String firstCode = COMPANY.approveHeld(GOOGLE, subject, browser.nonce());
            String secondCode = COMPANY.approveHeld(GOOGLE, subject, browser.nonce());
            ExecutorService pool = Executors.newFixedThreadPool(2);
            try {
                Future<String> first = pool.submit(() -> abandoned.comeBack(GOOGLE, firstCode));
                waitUntil(() -> askedCompany(firstCode));
                Future<String> second = pool.submit(() -> browser.comeBack(GOOGLE, secondCode));
                waitUntil(() -> second.isDone() || askedCompany(secondCode));
                COMPANY.release(firstCode);
                assertThat(first.get(10, TimeUnit.SECONDS)).isEqualTo("/");
                COMPANY.release(secondCode);
                String secondLocation = second.get(10, TimeUnit.SECONDS);

                assertThatCode(browser::me).doesNotThrowAnyException();
                assertThat(browser.logInByEmail(email, PASSWORD).getStatus()).isEqualTo(200);
                assertThat(browser.me().getStatus()).isEqualTo(200);
                assertThat(secondLocation).isEqualTo("/login?social=expired");
                assertThat(askedCompany(secondCode)).isFalse();
            } finally {
                pool.shutdownNow();
            }
        }

        private boolean askedCompany(String code) {
            return !COMPANY.tokenRequestBodiesOf(code).isEmpty();
        }

        private void waitUntil(BooleanSupplier condition) throws InterruptedException {
            Instant deadline = Instant.now().plusSeconds(2);
            while (!condition.getAsBoolean()) {
                assertThat(Instant.now()).isBefore(deadline);
                Thread.sleep(10);
            }
        }

        private void assertRejected(SocialLoginBrowser browser, String code) throws Exception {
            assertThat(browser.comeBack(GOOGLE, code)).isEqualTo("/login?social=failed");
            assertThat(browser.me().getStatus()).isEqualTo(401);
        }

        @Test
        @DisplayName("should redirect to /login?social=failed and stay logged out when the ID token signature is wrong")
        void rejectsWrongSignature() throws Exception {
            String subject = newSubject();
            linkedMember(subject);
            SocialLoginBrowser browser = newBrowser();
            browser.start(GOOGLE);

            assertRejected(browser, COMPANY.approveWithWrongSignature(GOOGLE, subject, browser.nonce()));
        }

        @Test
        @DisplayName("should redirect to /login?social=failed and stay logged out when the ID token issuer is wrong")
        void rejectsWrongIssuer() throws Exception {
            String subject = newSubject();
            linkedMember(subject);
            SocialLoginBrowser browser = newBrowser();
            browser.start(GOOGLE);

            assertRejected(browser, COMPANY.approve(GOOGLE, subject, browser.nonce(),
                    claims -> claims.issuer("https://other-issuer.example")));
        }

        @Test
        @DisplayName("should redirect to /login?social=failed and stay logged out when the ID token audience is wrong")
        void rejectsWrongAudience() throws Exception {
            String subject = newSubject();
            linkedMember(subject);
            SocialLoginBrowser browser = newBrowser();
            browser.start(GOOGLE);

            assertRejected(browser, COMPANY.approve(GOOGLE, subject, browser.nonce(),
                    claims -> claims.audience("another-client")));
        }

        @Test
        @DisplayName("should redirect to /login?social=failed and stay logged out when the ID token is expired")
        void rejectsExpiredToken() throws Exception {
            String subject = newSubject();
            linkedMember(subject);
            SocialLoginBrowser browser = newBrowser();
            browser.start(GOOGLE);
            Instant now = Instant.now();

            assertRejected(browser, COMPANY.approve(GOOGLE, subject, browser.nonce(),
                    claims -> claims.issueTime(Date.from(now.minusSeconds(900)))
                            .expirationTime(Date.from(now.minusSeconds(300)))));
        }

        @Test
        @DisplayName("should redirect to /login?social=failed and stay logged out when the ID token nonce is wrong")
        void rejectsWrongNonce() throws Exception {
            String subject = newSubject();
            linkedMember(subject);
            SocialLoginBrowser browser = newBrowser();
            browser.start(GOOGLE);

            assertRejected(browser, COMPANY.approve(GOOGLE, subject, "nonce-of-another-login"));
        }

        @Test
        @DisplayName("should redirect to /login?social=failed and stay logged out when the ID token is signed with RS512")
        void rejectsOtherAlgorithm() throws Exception {
            String subject = newSubject();
            linkedMember(subject);
            SocialLoginBrowser browser = newBrowser();
            browser.start(GOOGLE);

            assertRejected(browser, COMPANY.approveWithRs512(GOOGLE, subject, browser.nonce()));
        }

        @Test
        @DisplayName("should redirect to /login?social=cancelled when the visitor cancels at the provider")
        void reportsCancel() throws Exception {
            SocialLoginBrowser browser = newBrowser();
            browser.start(KAKAO);

            assertThat(browser.comeBack(KAKAO, browser.state(), null, "access_denied"))
                    .isEqualTo("/login?social=cancelled");
        }

        @Test
        @DisplayName("should redirect to /login?social=failed when the provider returns another error")
        void reportsProviderError() throws Exception {
            SocialLoginBrowser browser = newBrowser();
            browser.start(NAVER);

            assertThat(browser.comeBack(NAVER, browser.state(), null, "server_error")).isEqualTo("/login?social=failed");
        }

        @Test
        @DisplayName("should redirect to /login?social=failed when the token endpoint does not answer in 3 seconds")
        void givesUpOnSilentTokenEndpoint() throws Exception {
            SocialLoginBrowser browser = newBrowser();
            browser.start(GOOGLE);
            String code = COMPANY.approveButNeverAnswer();
            Instant startedAt = Instant.now();

            assertThat(browser.comeBack(GOOGLE, code)).isEqualTo("/login?social=failed");
            assertThat(Duration.between(startedAt, Instant.now()))
                    .isBetween(Duration.ofMillis(2_900), Duration.ofSeconds(5));
        }

        @Test
        @DisplayName("should redirect to /login?social=failed when the signing key endpoint does not answer in 3 seconds")
        void givesUpOnSilentKeyEndpoint() throws Exception {
            // 가짜 서버의 서명 키를 앱이 먼저 읽어 두어도 모르는 키 번호가 오면 다시 묻는다. 다른 테스트와 겹치지 않게 NAVER로 본다
            SocialLoginBrowser browser = newBrowser();
            browser.start(NAVER);
            String code = COMPANY.approveWithUnknownKey(NAVER, newSubject(), browser.nonce());
            COMPANY.silenceKeys(true);
            try {
                Instant startedAt = Instant.now();

                assertThat(browser.comeBack(NAVER, code)).isEqualTo("/login?social=failed");
                assertThat(Duration.between(startedAt, Instant.now()))
                        .isBetween(Duration.ofMillis(2_900), Duration.ofSeconds(5));
            } finally {
                COMPANY.silenceKeys(false);
            }
        }

        @Test
        @DisplayName("should leave no code, state, secret, token or subject in the application log when a login succeeds and another fails")
        void logsNoSecrets(CapturedOutput output) throws Exception {
            String subject = newSubject();
            linkedMember(subject);
            SocialLoginBrowser succeeded = newBrowser();
            succeeded.start(GOOGLE);
            String goodCode = COMPANY.approve(GOOGLE, subject, succeeded.nonce());
            assertThat(succeeded.comeBack(GOOGLE, goodCode)).isEqualTo("/");
            SocialLoginBrowser failed = newBrowser();
            failed.start(GOOGLE);
            String badCode = COMPANY.approve(GOOGLE, subject, "wrong-nonce");
            assertThat(failed.comeBack(GOOGLE, badCode)).isEqualTo("/login?social=failed");
            SocialLoginBrowser refused = newBrowser();
            refused.start(GOOGLE);
            assertThat(refused.comeBack(GOOGLE, "code-never-issued")).isEqualTo("/login?social=failed");

            // 실패는 남아 있고 비밀값만 없다. eyJ는 JWT의 첫 글자다
            assertThat(output.getAll()).contains("provider=GOOGLE")
                    .doesNotContain(goodCode, badCode, "code-never-issued", succeeded.state(), failed.state(),
                            refused.state(), FakeSocialCompany.CLIENT_SECRET, FakeSocialCompany.ACCESS_TOKEN, "eyJ",
                            subject);
        }
    }

    @Nested
    @DisplayName("POST /api/auth/social/signup")
    class SocialSignUp {

        @Test
        @DisplayName("should create a member with null email and log in when a waiting visitor sets a nickname")
        void createsMember() throws Exception {
            SocialLoginBrowser browser = newBrowser();
            browser.goThrough(COMPANY, NAVER, newSubject());
            String nickname = newNickname();

            MockHttpServletResponse response = browser.signUp(nickname);

            assertThat(response.getStatus()).isEqualTo(200);
            JsonNode me = objectMapper.readTree(browser.me().getContentAsString(StandardCharsets.UTF_8));
            assertThat(me.path("nickname").asText()).isEqualTo(nickname);
            assertThat(me.path("role").asText()).isEqualTo("MEMBER");
            assertThat(me.path("email").isNull()).isTrue();
        }

        @Test
        @DisplayName("should log in as the existing member and keep the new nickname unused when the same social account signed up elsewhere meanwhile")
        void logsInExistingMember() throws Exception {
            String subject = newSubject();
            SocialLoginBrowser late = newBrowser();
            late.goThrough(COMPANY, GOOGLE, subject);
            long memberId = linkedMember(subject);
            String unusedNickname = newNickname();

            assertThat(late.signUp(unusedNickname).getStatus()).isEqualTo(200);

            assertThat(late.memberId()).isEqualTo(memberId);
            assertThat(membersNamed(unusedNickname)).isZero();
        }

        @Test
        @DisplayName("should set the idle timeout to 7 days when a waiting visitor signs up")
        void restoresIdleTimeout() throws Exception {
            SocialLoginBrowser browser = newBrowser();
            browser.goThrough(COMPANY, GOOGLE, newSubject());
            String waiting = browser.sessionId();
            assertThat(sessionOf(browser).getMaxInactiveInterval()).isEqualTo(Duration.ofMinutes(10));

            browser.signUp(newNickname());

            assertThat(browser.sessionId()).isNotEqualTo(waiting);
            assertThat(sessionOf(browser).getMaxInactiveInterval()).isEqualTo(SEVEN_DAYS);
        }

        @Test
        @DisplayName("should create one member and log both in as it when two browsers sign up the same social account at once")
        void createsOneMemberForConcurrentSignUps() throws Exception {
            String subject = newSubject();
            List<SocialLoginBrowser> browsers = List.of(newBrowser(), newBrowser());
            for (SocialLoginBrowser browser : browsers) {
                assertThat(browser.goThrough(COMPANY, GOOGLE, subject)).isEqualTo("/signup/social");
            }
            List<String> nicknames = List.of(newNickname(), newNickname());
            CountDownLatch start = new CountDownLatch(1);
            ExecutorService pool = Executors.newFixedThreadPool(2);
            List<Future<Integer>> statuses = new ArrayList<>();
            for (int i = 0; i < 2; i++) {
                SocialLoginBrowser browser = browsers.get(i);
                String nickname = nicknames.get(i);
                statuses.add(pool.submit(() -> {
                    start.await();
                    return browser.signUp(nickname).getStatus();
                }));
            }
            start.countDown();
            for (Future<Integer> status : statuses) {
                assertThat(status.get()).isEqualTo(200);
            }
            pool.shutdown();

            assertThat(membersNamed(nicknames.get(0)) + membersNamed(nicknames.get(1))).isEqualTo(1);
            assertThat(browsers.get(0).memberId()).isEqualTo(browsers.get(1).memberId());
        }

        @Test
        @DisplayName("should return 409 MEMBER_NICKNAME_DUPLICATED and accept another nickname when the nickname is taken")
        void acceptsAnotherNickname() throws Exception {
            String taken = newNickname();
            memberService.signUp(new SignUpRequest("t" + UniqueSuffix.next() + "@example.com", PASSWORD, taken));
            SocialLoginBrowser browser = newBrowser();
            browser.goThrough(COMPANY, GOOGLE, newSubject());

            MockHttpServletResponse rejected = browser.signUp(taken);

            assertThat(rejected.getStatus()).isEqualTo(409);
            assertThat(codeIn(rejected)).isEqualTo("MEMBER_NICKNAME_DUPLICATED");
            assertThat(browser.signUp(newNickname()).getStatus()).isEqualTo(200);
        }

        @Test
        @DisplayName("should return 409 SOCIAL_SIGNUP_EXPIRED when nothing is waiting")
        void rejectsWithoutWaiting() throws Exception {
            MockHttpServletResponse response = newBrowser().signUp(newNickname());

            assertThat(response.getStatus()).isEqualTo(409);
            assertThat(codeIn(response)).isEqualTo("SOCIAL_SIGNUP_EXPIRED");
        }

        @Test
        @DisplayName("should return 400 when the nickname breaks the sign up rule")
        void rejectsInvalidNickname() throws Exception {
            SocialLoginBrowser browser = newBrowser();
            browser.goThrough(COMPANY, GOOGLE, newSubject());

            MockHttpServletResponse response = browser.signUp("가");

            assertThat(response.getStatus()).isEqualTo(400);
            assertThat(codeIn(response)).isEqualTo("INVALID_INPUT");
        }
    }

    @Nested
    @DisplayName("POST /api/auth/login")
    class EmailLogin {

        @Test
        @DisplayName("should record the login time and drop the pending social login and sign up when a member logs in by email")
        void clearsPendingSocialState() throws Exception {
            String email = "e" + UniqueSuffix.next() + "@example.com";
            memberService.signUp(new SignUpRequest(email, PASSWORD, newNickname()));
            SocialLoginBrowser browser = newBrowser();
            browser.goThrough(COMPANY, GOOGLE, newSubject());
            browser.start(GOOGLE);
            assertThat(sessionOf(browser).getAttributeNames()).contains("pendingSocialLogin", "pendingSocialSignUp");
            Instant before = Instant.now();

            browser.logInByEmail(email, PASSWORD);

            Session session = sessionOf(browser);
            assertThat(session.getAttributeNames()).doesNotContain("pendingSocialLogin", "pendingSocialSignUp");
            assertThat(session.<Instant>getAttribute("loggedInAt")).isBetween(before, Instant.now());
            assertThat(session.getMaxInactiveInterval()).isEqualTo(SEVEN_DAYS);
        }
    }

    @Nested
    @DisplayName("session")
    class BrokenSession {

        @Test
        @DisplayName("should treat the session as absent and let the member log in when its creation time is missing in redis")
        void readsIncompleteSessionAsAbsent() throws Exception {
            String email = "b" + UniqueSuffix.next() + "@example.com";
            memberService.signUp(new SignUpRequest(email, PASSWORD, newNickname()));
            SocialLoginBrowser browser = newBrowser();
            assertThat(browser.logInByEmail(email, PASSWORD).getStatus()).isEqualTo(200);
            assertThat(browser.me().getStatus()).isEqualTo(200);
            assertThat(redis.opsForHash().delete("spring:session:sessions:" + browser.sessionId(), "creationTime"))
                    .isEqualTo(1);

            assertThatCode(() -> assertThat(browser.me().getStatus()).isEqualTo(401)).doesNotThrowAnyException();
            assertThat(browser.logInByEmail(email, PASSWORD).getStatus()).isEqualTo(200);
            assertThat(browser.me().getStatus()).isEqualTo(200);
        }
    }

    @Nested
    @DisplayName("member")
    class MemberTable {

        @Test
        @DisplayName("should reject a row when only one of email and password hash is present")
        void rejectsHalfCredentials() {
            String email = "h" + UniqueSuffix.next() + "@example.com";

            Throwable emailOnly = catchThrowable(() -> jdbcTemplate.update(
                    "INSERT INTO member (email, nickname, role) VALUES (?, ?, 'MEMBER')", email, newNickname()));
            Throwable hashOnly = catchThrowable(() -> jdbcTemplate.update(
                    "INSERT INTO member (password_hash, nickname, role) VALUES ('hash', ?, 'MEMBER')", newNickname()));

            assertThat(emailOnly).isInstanceOf(DataIntegrityViolationException.class)
                    .hasMessageContaining("CK_MEMBER_CREDENTIALS");
            assertThat(hashOnly).isInstanceOf(DataIntegrityViolationException.class)
                    .hasMessageContaining("CK_MEMBER_CREDENTIALS");
        }
    }

    @Nested
    @DisplayName("social_account")
    class SocialAccountTable {

        @Test
        @DisplayName("should reject a second account of the same provider when the member already has one")
        void rejectsSecondAccountOfProvider() throws Exception {
            long memberId = linkedMember(newSubject());

            Throwable second = catchThrowable(() -> jdbcTemplate.update(
                    "INSERT INTO social_account (provider, subject, member_id) VALUES ('GOOGLE', ?, ?)",
                    newSubject(), memberId));

            assertThat(second).isInstanceOf(DataIntegrityViolationException.class)
                    .hasMessageContaining("UK_SOCIAL_ACCOUNT_MEMBER");
        }
    }
}
