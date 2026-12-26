package com.livestream.member;

import static com.livestream.member.SocialProvider.GOOGLE;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.livestream.TestcontainersConfiguration;
import com.livestream.UniqueSuffix;
import java.time.Instant;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.session.Session;
import org.springframework.session.SessionRepository;
import org.springframework.test.web.servlet.MockMvc;

// 가입을 막고 Google만 켠 환경. .env.example을 복사하고 값을 비운 것처럼 빈 문자열을 넣는다
@SpringBootTest(properties = "APP_SIGNUP_ENABLED=")
@AutoConfigureMockMvc
@Import({TestcontainersConfiguration.class, SocialSignUpClosedIntegrationTest.GoogleOnlyConfiguration.class})
class SocialSignUpClosedIntegrationTest {

    private static final FakeSocialCompany COMPANY = FakeSocialCompany.INSTANCE;

    @TestConfiguration
    static class GoogleOnlyConfiguration {

        @Bean
        @Primary
        SocialClients googleOnly() {
            return COMPANY.clients(GOOGLE);
        }
    }

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private SessionRepository<? extends Session> sessionRepository;

    private SocialLoginBrowser newBrowser() {
        return new SocialLoginBrowser(mockMvc, objectMapper);
    }

    private static String newNickname() {
        return "막힘" + UniqueSuffix.next();
    }

    private String codeIn(MockHttpServletResponse response) throws Exception {
        return objectMapper.readTree(response.getContentAsString()).path("code").asText();
    }

    private int count(String sql, Object value) {
        return jdbcTemplate.queryForObject(sql, Integer.class, value);
    }

    // 가입을 막기 전에 연결해 둔 회원
    private long linkedMember(String subject) {
        String nickname = newNickname();
        jdbcTemplate.update("INSERT INTO member (nickname, role) VALUES (?, 'MEMBER')", nickname);
        long memberId = jdbcTemplate.queryForObject("SELECT id FROM member WHERE nickname = ?", Long.class, nickname);
        jdbcTemplate.update("INSERT INTO social_account (provider, subject, member_id) VALUES ('GOOGLE', ?, ?)",
                subject, memberId);
        return memberId;
    }

    private static <S extends Session> void putWaitingSignUp(SessionRepository<S> repository, String sessionId,
                                                            String subject) {
        S session = repository.findById(sessionId);
        session.setAttribute("pendingSocialSignUp", new PendingSocialSignUp(GOOGLE, subject, Instant.now()));
        repository.save(session);
    }

    @Nested
    @DisplayName("POST /api/members")
    class EmailSignUp {

        @Test
        @DisplayName("should return 403 SIGNUP_CLOSED and create no member when the sign up setting is empty")
        void rejectsEmailSignUp() throws Exception {
            String nickname = newNickname();

            MockHttpServletResponse response = newBrowser().send(post("/api/members")
                    .header(HttpHeaders.ORIGIN, SocialLoginBrowser.ORIGIN)
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(objectMapper.writeValueAsString(new SignUpRequest(
                            "c" + UniqueSuffix.next() + "@example.com", "abcd1234", nickname))));

            assertThat(response.getStatus()).isEqualTo(403);
            assertThat(codeIn(response)).isEqualTo("SIGNUP_CLOSED");
            assertThat(count("SELECT COUNT(*) FROM member WHERE nickname = ?", nickname)).isZero();
        }
    }

    @Nested
    @DisplayName("GET /api/auth/social/{provider}/callback")
    class Callback {

        @Test
        @DisplayName("should log in the linked member when sign up is closed")
        void logsInLinkedMember() throws Exception {
            String subject = "closed-" + UniqueSuffix.next();
            long memberId = linkedMember(subject);
            SocialLoginBrowser browser = newBrowser();

            assertThat(browser.goThrough(COMPANY, GOOGLE, subject)).isEqualTo("/");
            assertThat(browser.memberId()).isEqualTo(memberId);
        }

        @Test
        @DisplayName("should redirect to /login?social=signup_closed and create no member when sign up is closed and the account is unknown")
        void rejectsUnknownAccount() throws Exception {
            String subject = "closed-" + UniqueSuffix.next();
            SocialLoginBrowser browser = newBrowser();

            assertThat(browser.goThrough(COMPANY, GOOGLE, subject)).isEqualTo("/login?social=signup_closed");
            assertThat(browser.me().getStatus()).isEqualTo(401);
            assertThat(count("SELECT COUNT(*) FROM social_account WHERE subject = ?", subject)).isZero();
            // 기다리는 가입도 남지 않아 닉네임을 보내도 가입되지 않는다
            assertThat(browser.signUp(newNickname()).getStatus()).isEqualTo(409);
        }

        @Test
        @DisplayName("should return 404 SOCIAL_PROVIDER_NOT_FOUND when the provider is not enabled")
        void rejectsDisabledProvider() throws Exception {
            MockHttpServletResponse response = newBrowser().send(get("/api/auth/social/naver/callback"));

            assertThat(response.getStatus()).isEqualTo(404);
            assertThat(codeIn(response)).isEqualTo("SOCIAL_PROVIDER_NOT_FOUND");
        }
    }

    @Nested
    @DisplayName("POST /api/auth/social/{provider}/start")
    class Start {

        @Test
        @DisplayName("should return 404 SOCIAL_PROVIDER_NOT_FOUND when the provider is not enabled")
        void rejectsDisabledProvider() throws Exception {
            MockHttpServletResponse response = newBrowser().send(SocialLoginBrowser.startRequest(SocialProvider.KAKAO));

            assertThat(response.getStatus()).isEqualTo(404);
            assertThat(codeIn(response)).isEqualTo("SOCIAL_PROVIDER_NOT_FOUND");
        }
    }

    @Nested
    @DisplayName("POST /api/auth/social/signup")
    class SocialSignUp {

        @Test
        @DisplayName("should return 403 SIGNUP_CLOSED and create no member when sign up closes while a visitor is waiting")
        void rejectsWaitingVisitor() throws Exception {
            SocialLoginBrowser browser = newBrowser();
            browser.start(GOOGLE);
            putWaitingSignUp(sessionRepository, browser.sessionId(), "closed-" + UniqueSuffix.next());
            String nickname = newNickname();

            MockHttpServletResponse response = browser.signUp(nickname);

            assertThat(response.getStatus()).isEqualTo(403);
            assertThat(codeIn(response)).isEqualTo("SIGNUP_CLOSED");
            assertThat(count("SELECT COUNT(*) FROM member WHERE nickname = ?", nickname)).isZero();
        }
    }
}
