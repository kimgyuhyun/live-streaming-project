package com.livestream.member;

import static com.livestream.member.SocialProvider.GOOGLE;
import static com.livestream.member.SocialProvider.KAKAO;
import static com.livestream.member.SocialProvider.NAVER;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.BDDMockito.willAnswer;
import static org.mockito.BDDMockito.willThrow;
import static org.mockito.Mockito.mock;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.livestream.TestcontainersConfiguration;
import com.livestream.UniqueSuffix;
import com.livestream.common.error.BusinessException;
import com.livestream.common.error.ErrorCode;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.BrokenBarrierException;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.data.redis.RedisConnectionFailureException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.session.Session;
import org.springframework.session.SessionRepository;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.support.TransactionTemplate;

// 진짜 Oracle·Redis와 보안 필터·Spring Session 필터를 모두 거친다. 회사만 가짜 서버(FakeSocialCompany)다.
// DB를 테스트끼리 같이 쓰므로 회원과 소셜 계정은 매번 새로 만든다
@SpringBootTest
@AutoConfigureMockMvc
@Import({TestcontainersConfiguration.class, SocialLoginIntegrationTest.FakeCompanyConfiguration.class})
class SocialLinkIntegrationTest {

    private static final FakeSocialCompany COMPANY = FakeSocialCompany.INSTANCE;
    private static final String PASSWORD = "abcd1234";
    private static final String WRONG_PASSWORD = "wrong1234";

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private MemberService memberService;

    @Autowired
    private MemberMapper memberMapper;

    @Autowired
    private SocialAccountMapper socialAccountMapper;

    @Autowired
    private TransactionTemplate transactionTemplate;

    @Autowired
    private SessionRepository<? extends Session> sessionRepository;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    // 이메일로 가입한 회원
    private record EmailMember(long id, String email) {
    }

    private EmailMember emailMember() {
        String email = "l" + UniqueSuffix.next() + "@example.com";
        return new EmailMember(memberService.signUp(new SignUpRequest(email, PASSWORD, newNickname())).id(), email);
    }

    // 비밀번호 없이 소셜 계정만 연결한 회원
    private long socialMember(SocialProvider... providers) {
        String nickname = newNickname();
        jdbcTemplate.update("INSERT INTO member (nickname, role) VALUES (?, 'MEMBER')", nickname);
        long memberId = jdbcTemplate.queryForObject("SELECT id FROM member WHERE nickname = ?", Long.class, nickname);
        for (SocialProvider provider : providers) {
            link(memberId, provider, newSubject());
        }
        return memberId;
    }

    private void link(long memberId, SocialProvider provider, String subject) {
        jdbcTemplate.update("INSERT INTO social_account (provider, subject, member_id) VALUES (?, ?, ?)",
                provider.name(), subject, memberId);
    }

    // DB에 남은 연결. "회사 회원번호" 모양이다
    private List<String> linksOf(long memberId) {
        return jdbcTemplate.queryForList(
                "SELECT provider || ' ' || subject FROM social_account WHERE member_id = ? ORDER BY provider",
                String.class, memberId);
    }

    private int linksWith(String subject) {
        return jdbcTemplate.queryForObject("SELECT COUNT(*) FROM social_account WHERE subject = ?", Integer.class,
                subject);
    }

    private SocialLoginBrowser newBrowser() {
        return new SocialLoginBrowser(mockMvc, objectMapper);
    }

    private SocialLoginBrowser loggedIn(EmailMember member) throws Exception {
        SocialLoginBrowser browser = newBrowser();
        assertThat(browser.logInByEmail(member.email(), PASSWORD).getStatus()).isEqualTo(200);
        return browser;
    }

    private static String newSubject() {
        return "subject-" + UniqueSuffix.next();
    }

    private static String newNickname() {
        return "연결" + UniqueSuffix.next();
    }

    private void assertError(MockHttpServletResponse response, int status, String code) throws Exception {
        assertThat(response.getStatus()).isEqualTo(status);
        assertThat(objectMapper.readTree(response.getContentAsString()).path("code").asText()).isEqualTo(code);
    }

    private static <S extends Session> void putInSession(SessionRepository<S> repository, SocialLoginBrowser browser,
                                                         String name, Object value) {
        S session = repository.findById(browser.sessionId());
        session.setAttribute(name, value);
        repository.save(session);
    }

    private static IdentityProof justLoggedIn() {
        return new IdentityProof(null, Instant.now(), "10.0.0.1");
    }

    @Nested
    @DisplayName("GET /api/me/social")
    class Linked {

        @Test
        @DisplayName("should list only the providers this member has linked when another member has linked others")
        void listsOwnLinks() throws Exception {
            EmailMember member = emailMember();
            link(member.id(), NAVER, newSubject());
            link(member.id(), GOOGLE, newSubject());
            socialMember(KAKAO);

            MockHttpServletResponse response = loggedIn(member).send(get("/api/me/social"));

            assertThat(response.getStatus()).isEqualTo(200);
            assertThat(response.getContentAsString()).isEqualTo("{\"linked\":[\"GOOGLE\",\"NAVER\"]}");
        }
    }

    @Nested
    @DisplayName("/api/me/social")
    class WithoutLogin {

        @Test
        @DisplayName("should return 401 when a visitor without login lists, links or unlinks")
        void rejectsVisitor() throws Exception {
            assertError(newBrowser().send(get("/api/me/social")), 401, "UNAUTHENTICATED");
            assertError(newBrowser().startLink(GOOGLE, PASSWORD), 401, "UNAUTHENTICATED");
            assertError(newBrowser().unlink(GOOGLE, PASSWORD), 401, "UNAUTHENTICATED");
        }
    }

    @Nested
    @DisplayName("POST /api/me/social/{provider}/start")
    class Start {

        @Test
        @DisplayName("should return a url of the company with a new state when a member sends the correct password")
        void returnsUrl() throws Exception {
            SocialLoginBrowser browser = loggedIn(emailMember());

            MockHttpServletResponse first = browser.startLink(GOOGLE, PASSWORD);
            assertThat(first.getStatus()).isEqualTo(200);
            assertThat(browser.urlIn(first)).startsWith(COMPANY.issuer(GOOGLE) + "/authorize?");
            String firstState = browser.state();
            assertThat(browser.startLink(GOOGLE, PASSWORD).getStatus()).isEqualTo(200);

            assertThat(browser.state()).hasSizeGreaterThanOrEqualTo(32).isNotEqualTo(firstState);
        }

        @Test
        @DisplayName("should accept the correct password when it was wrong four times before")
        void acceptsAfterFourFailures() throws Exception {
            SocialLoginBrowser browser = loggedIn(emailMember());
            for (int i = 0; i < 4; i++) {
                assertError(browser.startLink(GOOGLE, WRONG_PASSWORD), 400, "MEMBER_PASSWORD_MISMATCH");
            }

            assertThat(browser.startLink(GOOGLE, PASSWORD).getStatus()).isEqualTo(200);
        }

        @Test
        @DisplayName("should return 400 without counting when the password is missing or blank five times")
        void doesNotCountMissingPassword() throws Exception {
            SocialLoginBrowser browser = loggedIn(emailMember());
            for (String password : Arrays.asList(null, "", null, "", null)) {
                assertError(browser.startLink(GOOGLE, password), 400, "INVALID_INPUT");
            }

            assertThat(browser.startLink(GOOGLE, PASSWORD).getStatus()).isEqualTo(200);
        }

        @Test
        @DisplayName("should return 400 MEMBER_PASSWORD_MISMATCH when the password is wrong")
        void rejectsWrongPassword() throws Exception {
            assertError(loggedIn(emailMember()).startLink(GOOGLE, WRONG_PASSWORD), 400, "MEMBER_PASSWORD_MISMATCH");
        }

        @Test
        @DisplayName("should return 400 INVALID_INPUT when the password is longer than 64 characters")
        void rejectsLongPassword() throws Exception {
            assertError(loggedIn(emailMember()).startLink(GOOGLE, "a1".repeat(32) + "a"), 400, "INVALID_INPUT");
        }

        @Test
        @DisplayName("should return 403 RECENT_LOGIN_REQUIRED when a member without a password logged in more than 10 minutes ago")
        void requiresRecentLogin() throws Exception {
            String subject = newSubject();
            link(socialMember(), GOOGLE, subject);
            SocialLoginBrowser browser = newBrowser();
            assertThat(browser.goThrough(COMPANY, GOOGLE, subject)).isEqualTo("/");
            putInSession(sessionRepository, browser, "loggedInAt", Instant.now().minus(Duration.ofMinutes(11)));

            assertError(browser.startLink(KAKAO, null), 403, "RECENT_LOGIN_REQUIRED");
        }

        @Test
        @DisplayName("should return 409 SOCIAL_PROVIDER_LINKED when the provider is already linked")
        void rejectsLinkedProvider() throws Exception {
            EmailMember member = emailMember();
            link(member.id(), GOOGLE, newSubject());

            assertError(loggedIn(member).startLink(GOOGLE, PASSWORD), 409, "SOCIAL_PROVIDER_LINKED");
        }

        @Test
        @DisplayName("should return 404 SOCIAL_PROVIDER_NOT_FOUND without counting an attempt when the provider is unknown")
        void rejectsUnknownProvider() throws Exception {
            SocialLoginBrowser browser = loggedIn(emailMember());
            for (int i = 0; i < 5; i++) {
                assertError(browser.send(browser.socialRequest("github/start", WRONG_PASSWORD)), 404,
                        "SOCIAL_PROVIDER_NOT_FOUND");
            }

            assertThat(browser.startLink(GOOGLE, PASSWORD).getStatus()).isEqualTo(200);
        }
    }

    @Nested
    @DisplayName("GET /api/auth/social/{provider}/callback")
    class Callback {

        @Test
        @DisplayName("should redirect to /me/profile?social=linked and log in as the same member with that account after logout when a member with a password links Google")
        void linksAndLogsIn() throws Exception {
            EmailMember member = emailMember();
            String subject = newSubject();
            SocialLoginBrowser browser = loggedIn(member);

            assertThat(browser.goThroughLink(COMPANY, GOOGLE, subject, PASSWORD))
                    .isEqualTo("/me/profile?social=linked");

            browser.logOut();
            assertThat(browser.me().getStatus()).isEqualTo(401);
            assertThat(browser.goThrough(COMPANY, GOOGLE, subject)).isEqualTo("/");
            assertThat(browser.memberId()).isEqualTo(member.id());
        }

        @Test
        @DisplayName("should link another provider when a social member who just logged in returns")
        void linksForSocialMember() throws Exception {
            String google = newSubject();
            long memberId = socialMember();
            link(memberId, GOOGLE, google);
            String kakao = newSubject();
            SocialLoginBrowser browser = newBrowser();
            assertThat(browser.goThrough(COMPANY, GOOGLE, google)).isEqualTo("/");

            assertThat(browser.goThroughLink(COMPANY, KAKAO, kakao, null)).isEqualTo("/me/profile?social=linked");

            assertThat(linksOf(memberId)).containsExactly("GOOGLE " + google, "KAKAO " + kakao);
        }

        @Test
        @DisplayName("should redirect both to /me/profile?social=linked when one member returns with the same account from two browsers")
        void acceptsSameAccountTwice() throws Exception {
            EmailMember member = emailMember();
            String subject = newSubject();
            SocialLoginBrowser first = loggedIn(member);
            SocialLoginBrowser second = loggedIn(member);
            assertThat(first.startLink(GOOGLE, PASSWORD).getStatus()).isEqualTo(200);
            assertThat(second.startLink(GOOGLE, PASSWORD).getStatus()).isEqualTo(200);

            assertThat(first.comeBack(GOOGLE, COMPANY.approve(GOOGLE, subject, first.nonce())))
                    .isEqualTo("/me/profile?social=linked");
            assertThat(second.comeBack(GOOGLE, COMPANY.approve(GOOGLE, subject, second.nonce())))
                    .isEqualTo("/me/profile?social=linked");
            assertThat(linksOf(member.id())).containsExactly("GOOGLE " + subject);
        }

        @Test
        @DisplayName("should link only the first one and redirect the second to /me/profile?social=already_linked when two browsers return with different accounts of one provider")
        void keepsFirstAccount() throws Exception {
            EmailMember member = emailMember();
            String firstSubject = newSubject();
            SocialLoginBrowser first = loggedIn(member);
            SocialLoginBrowser second = loggedIn(member);
            assertThat(first.startLink(GOOGLE, PASSWORD).getStatus()).isEqualTo(200);
            assertThat(second.startLink(GOOGLE, PASSWORD).getStatus()).isEqualTo(200);

            assertThat(first.comeBack(GOOGLE, COMPANY.approve(GOOGLE, firstSubject, first.nonce())))
                    .isEqualTo("/me/profile?social=linked");
            assertThat(second.comeBack(GOOGLE, COMPANY.approve(GOOGLE, newSubject(), second.nonce())))
                    .isEqualTo("/me/profile?social=already_linked");
            assertThat(linksOf(member.id())).containsExactly("GOOGLE " + firstSubject);
        }

        @Test
        @DisplayName("should change the session id and keep the 7 day idle timeout when an account is linked")
        void changesSessionId() throws Exception {
            EmailMember member = emailMember();
            SocialLoginBrowser browser = loggedIn(member);
            String before = browser.sessionId();

            assertThat(browser.goThroughLink(COMPANY, GOOGLE, newSubject(), PASSWORD))
                    .isEqualTo("/me/profile?social=linked");

            assertThat(browser.sessionId()).isNotEqualTo(before);
            assertThat(sessionRepository.findById(before)).isNull();
            assertThat(sessionRepository.findById(browser.sessionId()).getMaxInactiveInterval())
                    .isEqualTo(Duration.ofDays(7));
            assertThat(browser.memberId()).isEqualTo(member.id());
        }

        @Test
        @DisplayName("should redirect to /me/profile?social=already_linked and keep both members' links when the account belongs to another member")
        void rejectsAccountOfAnotherMember() throws Exception {
            String taken = newSubject();
            long owner = socialMember();
            link(owner, GOOGLE, taken);
            EmailMember member = emailMember();
            String mine = newSubject();
            link(member.id(), KAKAO, mine);

            assertThat(loggedIn(member).goThroughLink(COMPANY, GOOGLE, taken, PASSWORD))
                    .isEqualTo("/me/profile?social=already_linked");

            assertThat(linksOf(owner)).containsExactly("GOOGLE " + taken);
            assertThat(linksOf(member.id())).containsExactly("KAKAO " + mine);
        }

        @Test
        @DisplayName("should redirect to /login?social=expired and link nobody when the member logged out after starting to link")
        void rejectsAfterLogout() throws Exception {
            SocialLoginBrowser browser = loggedIn(emailMember());
            assertThat(browser.startLink(GOOGLE, PASSWORD).getStatus()).isEqualTo(200);
            String subject = newSubject();
            browser.logOut();

            assertThat(browser.comeBack(GOOGLE, COMPANY.approve(GOOGLE, subject, browser.nonce())))
                    .isEqualTo("/login?social=expired");
            assertThat(linksWith(subject)).isZero();
        }

        @Test
        @DisplayName("should redirect to /me/profile?social=expired and link nobody when another member logged in after linking started")
        void rejectsAfterAnotherLogin() throws Exception {
            SocialLoginBrowser browser = loggedIn(emailMember());
            assertThat(browser.startLink(GOOGLE, PASSWORD).getStatus()).isEqualTo(200);
            String subject = newSubject();
            assertThat(browser.logInByEmail(emailMember().email(), PASSWORD).getStatus()).isEqualTo(200);

            assertThat(browser.comeBack(GOOGLE, COMPANY.approve(GOOGLE, subject, browser.nonce())))
                    .isEqualTo("/me/profile?social=expired");
            assertThat(linksWith(subject)).isZero();
        }

        @Test
        @DisplayName("should redirect to /me/profile?social=failed and link nobody when the pending link belongs to another member")
        void rejectsPendingOfAnotherMember() throws Exception {
            SocialLoginBrowser browser = loggedIn(emailMember());
            assertThat(browser.startLink(GOOGLE, PASSWORD).getStatus()).isEqualTo(200);
            PendingSocialLogin pending = sessionRepository.findById(browser.sessionId())
                    .getAttribute("pendingSocialLogin");
            putInSession(sessionRepository, browser, "pendingSocialLogin", new PendingSocialLogin(pending.provider(),
                    pending.request(), pending.startedAt(), emailMember().id()));
            String subject = newSubject();
            String code = COMPANY.approve(GOOGLE, subject, browser.nonce());

            assertThat(browser.comeBack(GOOGLE, code)).isEqualTo("/me/profile?social=failed");
            assertThat(linksWith(subject)).isZero();
            assertThat(COMPANY.tokenRequestBodiesOf(code)).isEmpty();
        }

        @Test
        @DisplayName("should redirect to /me/profile?social=expired and let the pending link finish when the state differs")
        void keepsPendingWhenStateDiffers() throws Exception {
            SocialLoginBrowser browser = loggedIn(emailMember());
            assertThat(browser.startLink(GOOGLE, PASSWORD).getStatus()).isEqualTo(200);
            String code = COMPANY.approve(GOOGLE, newSubject(), browser.nonce());

            assertThat(browser.comeBack(GOOGLE, "other-state", code, null)).isEqualTo("/me/profile?social=expired");
            assertThat(browser.comeBack(GOOGLE, code)).isEqualTo("/me/profile?social=linked");
        }

        @Test
        @DisplayName("should redirect to /me/profile?social=cancelled when the member cancels linking at the provider")
        void reportsCancel() throws Exception {
            SocialLoginBrowser browser = loggedIn(emailMember());
            assertThat(browser.startLink(GOOGLE, PASSWORD).getStatus()).isEqualTo(200);

            assertThat(browser.comeBack(GOOGLE, browser.state(), null, "access_denied"))
                    .isEqualTo("/me/profile?social=cancelled");
        }
    }

    @Nested
    @DisplayName("POST /api/me/social/{provider}/unlink")
    class UnlinkApi {

        @Test
        @DisplayName("should keep this device logged in and log out the other device when a link is removed")
        void logsOutOtherDevice() throws Exception {
            EmailMember member = emailMember();
            link(member.id(), GOOGLE, newSubject());
            SocialLoginBrowser here = loggedIn(member);
            SocialLoginBrowser there = loggedIn(member);

            assertThat(here.unlink(GOOGLE, PASSWORD).getStatus()).isEqualTo(204);

            assertThat(here.me().getStatus()).isEqualTo(200);
            assertThat(there.me().getStatus()).isEqualTo(401);
        }

        @Test
        @DisplayName("should treat the account as unknown when it logs in after being unlinked")
        void forgetsAccount() throws Exception {
            EmailMember member = emailMember();
            String subject = newSubject();
            link(member.id(), GOOGLE, subject);

            assertThat(loggedIn(member).unlink(GOOGLE, PASSWORD).getStatus()).isEqualTo(204);

            assertThat(newBrowser().goThrough(COMPANY, GOOGLE, subject)).isEqualTo("/signup/social");
        }

        @Test
        @DisplayName("should remove the only link when the member has a password")
        void removesOnlyLinkWithPassword() throws Exception {
            EmailMember member = emailMember();
            link(member.id(), KAKAO, newSubject());

            assertThat(loggedIn(member).unlink(KAKAO, PASSWORD).getStatus()).isEqualTo(204);

            assertThat(linksOf(member.id())).isEmpty();
        }

        @Test
        @DisplayName("should block unlink, link and email login with 429 when linking and unlinking got five wrong passwords in total")
        void blocksAfterFiveFailures() throws Exception {
            EmailMember member = emailMember();
            link(member.id(), GOOGLE, newSubject());
            SocialLoginBrowser browser = loggedIn(member);
            for (int i = 0; i < 3; i++) {
                assertError(browser.unlink(GOOGLE, WRONG_PASSWORD), 400, "MEMBER_PASSWORD_MISMATCH");
            }
            for (int i = 0; i < 2; i++) {
                assertError(browser.startLink(KAKAO, WRONG_PASSWORD), 400, "MEMBER_PASSWORD_MISMATCH");
            }

            assertError(browser.unlink(GOOGLE, PASSWORD), 429, "MEMBER_LOGIN_BLOCKED");
            assertError(browser.startLink(KAKAO, PASSWORD), 429, "MEMBER_LOGIN_BLOCKED");
            assertError(newBrowser().logInByEmail(member.email(), PASSWORD), 429, "MEMBER_LOGIN_BLOCKED");
        }

        @Test
        @DisplayName("should return 400 without counting when the password is missing or blank five times")
        void doesNotCountMissingPassword() throws Exception {
            EmailMember member = emailMember();
            link(member.id(), GOOGLE, newSubject());
            SocialLoginBrowser browser = loggedIn(member);
            for (String password : Arrays.asList(null, "", null, "", null)) {
                assertError(browser.unlink(GOOGLE, password), 400, "INVALID_INPUT");
            }

            assertThat(browser.unlink(GOOGLE, PASSWORD).getStatus()).isEqualTo(204);
        }

        @Test
        @DisplayName("should return 204 and keep the other device logged in when the provider is not linked")
        void ignoresMissingLink() throws Exception {
            EmailMember member = emailMember();
            link(member.id(), GOOGLE, newSubject());
            SocialLoginBrowser here = loggedIn(member);
            SocialLoginBrowser there = loggedIn(member);

            assertThat(here.unlink(KAKAO, PASSWORD).getStatus()).isEqualTo(204);

            assertThat(there.me().getStatus()).isEqualTo(200);
        }

        @Test
        @DisplayName("should return 400 MEMBER_PASSWORD_MISMATCH and keep the link when the password is wrong")
        void rejectsWrongPassword() throws Exception {
            EmailMember member = emailMember();
            String subject = newSubject();
            link(member.id(), GOOGLE, subject);

            assertError(loggedIn(member).unlink(GOOGLE, WRONG_PASSWORD), 400, "MEMBER_PASSWORD_MISMATCH");

            assertThat(linksOf(member.id())).containsExactly("GOOGLE " + subject);
        }
    }

    // 켜진 회사와 실패 지점을 바꾸려고 서비스를 직접 만든다. DB는 진짜다
    @Nested
    @DisplayName("unlink")
    class Unlink {

        private SocialLinkService service(SocialAccountMapper mapper, MemberService sessions,
                                          SocialProvider... enabled) {
            return new SocialLinkService(COMPANY.clients(enabled), mapper, memberMapper, sessions, transactionTemplate);
        }

        private List<SocialProvider> providersOf(long memberId) {
            return linksOf(memberId).stream().map(link -> SocialProvider.valueOf(link.split(" ")[0])).toList();
        }

        @Test
        @DisplayName("should remove the link of a disabled provider when an enabled one is left")
        void removesDisabledProvider() {
            long memberId = socialMember(GOOGLE, NAVER);

            service(socialAccountMapper, memberService, GOOGLE).unlink(memberId, NAVER, "session-1", justLoggedIn());

            assertThat(providersOf(memberId)).containsExactly(GOOGLE);
        }

        @Test
        @DisplayName("should remove only one link and throw SOCIAL_LAST_LOGIN_METHOD for the other when two service instances unlink two links of a member without a password at once")
        void keepsOneLinkWhenConcurrent() throws Exception {
            long memberId = socialMember(GOOGLE, KAKAO);
            // 잠그지 않으면 두 요청이 모두 연결 2개를 읽은 뒤에 지운다. 잠그면 둘이 함께 여기 오지 못해 2초 뒤 혼자 간다
            SocialAccountMapper meeting = new MeetingMapper(socialAccountMapper, new CyclicBarrier(2));
            ExecutorService pool = Executors.newFixedThreadPool(2);
            List<Future<Optional<ErrorCode>>> results = new ArrayList<>();
            try {
                for (SocialProvider provider : List.of(GOOGLE, KAKAO)) {
                    SocialLinkService server = service(meeting, memberService, GOOGLE, KAKAO);
                    results.add(pool.submit(() -> {
                        try {
                            server.unlink(memberId, provider, "session-1", justLoggedIn());
                            return Optional.empty();
                        } catch (BusinessException e) {
                            return Optional.of(e.getCode());
                        }
                    }));
                }

                assertThat(List.of(results.get(0).get(20, TimeUnit.SECONDS), results.get(1).get(20, TimeUnit.SECONDS)))
                        .containsExactlyInAnyOrder(Optional.empty(), Optional.of(ErrorCode.SOCIAL_LAST_LOGIN_METHOD));
                assertThat(linksOf(memberId)).hasSize(1);
            } finally {
                pool.shutdownNow();
            }
        }

        @Test
        @DisplayName("should throw SOCIAL_LAST_LOGIN_METHOD and keep the link when only a disabled provider would be left")
        void rejectsLastEnabledProvider() {
            long memberId = socialMember(GOOGLE, NAVER);

            assertThatThrownBy(() -> service(socialAccountMapper, memberService, GOOGLE)
                    .unlink(memberId, GOOGLE, "session-1", justLoggedIn()))
                    .isInstanceOf(BusinessException.class).extracting("code")
                    .isEqualTo(ErrorCode.SOCIAL_LAST_LOGIN_METHOD);

            assertThat(providersOf(memberId)).containsExactly(GOOGLE, NAVER);
        }

        @Test
        @DisplayName("should keep the link when deleting the other sessions fails")
        void rollsBackWhenSessionsRemain() {
            long memberId = socialMember(GOOGLE, KAKAO);
            MemberService failing = mock(MemberService.class);
            willThrow(new RedisConnectionFailureException("redis down")).given(failing)
                    .deleteOtherSessions(anyLong(), any());

            assertThatThrownBy(() -> service(socialAccountMapper, failing, GOOGLE, KAKAO)
                    .unlink(memberId, GOOGLE, "session-1", justLoggedIn()))
                    .isInstanceOf(RedisConnectionFailureException.class);

            assertThat(providersOf(memberId)).containsExactly(GOOGLE, KAKAO);
        }

        @Test
        @DisplayName("should log out a device that logged in with the removed account when its login finished after the other sessions were deleted and before the unlink committed")
        void logsOutDeviceLoggedInDuringUnlink() throws Exception {
            String subject = newSubject();
            long memberId = socialMember(KAKAO);
            link(memberId, GOOGLE, subject);
            SocialLoginBrowser late = newBrowser();
            AtomicReference<String> lateLogin = new AtomicReference<>();
            ExecutorService pool = Executors.newSingleThreadExecutor();
            MemberService slow = mock(MemberService.class);
            // 처음 지운 직후에 로그인한다. 같은 스레드면 해제의 트랜잭션에 들어가 지워진 연결을 보므로 따로 돌린다
            willAnswer(call -> {
                memberService.deleteOtherSessions(call.getArgument(0), call.getArgument(1));
                if (lateLogin.get() == null) {
                    lateLogin.set(pool.submit(() -> late.goThrough(COMPANY, GOOGLE, subject))
                            .get(20, TimeUnit.SECONDS));
                }
                return null;
            }).given(slow).deleteOtherSessions(anyLong(), any());
            try {
                service(socialAccountMapper, slow, GOOGLE, KAKAO)
                        .unlink(memberId, GOOGLE, "session-1", justLoggedIn());
            } finally {
                pool.shutdownNow();
            }

            assertThat(lateLogin.get()).isEqualTo("/");
            assertThat(providersOf(memberId)).containsExactly(KAKAO);
            assertThat(late.me().getStatus()).isEqualTo(401);
        }
    }

    // 연결을 읽은 두 요청이 서로 기다렸다가 함께 나아간다
    private record MeetingMapper(SocialAccountMapper real, CyclicBarrier bothRead) implements SocialAccountMapper {

        @Override
        public void insert(long memberId, SocialProvider provider, String subject) {
            real.insert(memberId, provider, subject);
        }

        @Override
        public Optional<Member> findMember(SocialProvider provider, String subject) {
            return real.findMember(provider, subject);
        }

        @Override
        public List<SocialProvider> findProviders(long memberId) {
            List<SocialProvider> providers = real.findProviders(memberId);
            try {
                bothRead.await(2, TimeUnit.SECONDS);
            } catch (TimeoutException | BrokenBarrierException e) {
                // 다른 요청이 잠금을 기다리고 있어 만나지 못했다
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            return providers;
        }

        @Override
        public void delete(long memberId, SocialProvider provider) {
            real.delete(memberId, provider);
        }
    }
}
