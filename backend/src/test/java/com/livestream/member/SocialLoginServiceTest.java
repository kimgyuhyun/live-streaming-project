package com.livestream.member;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.willAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

import com.livestream.common.error.BusinessException;
import com.livestream.common.error.ErrorCode;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.security.oauth2.core.endpoint.OAuth2AuthorizationRequest;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

// 회사와의 확인은 SocialIdentityVerifierTest와 SocialLoginIntegrationTest가 본다
class SocialLoginServiceTest {

    private static final Instant STARTED_AT = Instant.parse("2026-12-26T00:00:00Z");
    private static final Duration JUST_BEFORE_LIMIT = Duration.ofMinutes(9).plusSeconds(59);
    private static final Duration LIMIT = Duration.ofMinutes(10);
    private static final String SUBJECT = "subject-1";
    private static final String NICKNAME = "시청자1";

    private SocialIdentityVerifier verifier;
    private SocialAccountMapper socialAccountMapper;
    private MemberMapper memberMapper;

    @BeforeEach
    void setUp() {
        verifier = mock(SocialIdentityVerifier.class);
        socialAccountMapper = mock(SocialAccountMapper.class);
        memberMapper = mock(MemberMapper.class);
        willAnswer(invocation -> {
            invocation.<Member>getArgument(0).setId(7L);
            return null;
        }).given(memberMapper).insert(any(Member.class));
    }

    private SocialLoginService serviceAt(Instant now) {
        return new SocialLoginService(FakeSocialCompany.INSTANCE.clients(SocialProvider.GOOGLE), verifier,
                socialAccountMapper, memberMapper, new SignUpPolicy("true"),
                new TransactionTemplate(mock(PlatformTransactionManager.class)), Clock.fixed(now, ZoneOffset.UTC));
    }

    private static Member member(long id) {
        Member member = new Member(null, null, NICKNAME, Role.MEMBER);
        member.setId(id);
        return member;
    }

    @Nested
    @DisplayName("complete")
    class Complete {

        private final PendingSocialLogin pending = new PendingSocialLogin(SocialProvider.GOOGLE,
                OAuth2AuthorizationRequest.authorizationCode().clientId("id").authorizationUri("http://a.example")
                        .redirectUri("http://b.example").scope("openid").state("state-1").build(),
                STARTED_AT, null);

        @Test
        @DisplayName("should accept the return when 9 minutes 59 seconds have passed since the start")
        void acceptsJustBeforeLimit() {
            given(verifier.verify(any(), eq(pending.request()), eq("code-1"), eq("state-1"))).willReturn(SUBJECT);
            given(socialAccountMapper.findMember(SocialProvider.GOOGLE, SUBJECT)).willReturn(Optional.of(member(3L)));

            SocialCallbackResult result = serviceAt(STARTED_AT.plus(JUST_BEFORE_LIMIT))
                    .complete(pending, "code-1", "state-1", null);

            assertThat(result).isEqualTo(new SocialCallbackResult.LoggedIn(
                    new MemberResponse(3L, null, NICKNAME, Role.MEMBER)));
        }

        @Test
        @DisplayName("should fail with EXPIRED when exactly 10 minutes have passed since the start")
        void expiresAtLimit() {
            SocialCallbackResult result = serviceAt(STARTED_AT.plus(LIMIT)).complete(pending, "code-1", "state-1", null);

            assertThat(result).isEqualTo(new SocialCallbackResult.Failed(SocialLoginFailure.EXPIRED));
            verify(verifier, never()).verify(any(), any(), any(), any());
        }

        @Test
        @DisplayName("should fail with FAILED without asking the provider when the return has no code")
        void failsWithoutCode() {
            SocialCallbackResult result = serviceAt(STARTED_AT).complete(pending, null, "state-1", null);

            assertThat(result).isEqualTo(new SocialCallbackResult.Failed(SocialLoginFailure.FAILED));
            verify(verifier, never()).verify(any(), any(), any(), any());
        }
    }

    @Nested
    @DisplayName("signUp")
    class SignUp {

        private final PendingSocialSignUp pending = new PendingSocialSignUp(SocialProvider.GOOGLE, SUBJECT, STARTED_AT);

        @Test
        @DisplayName("should accept the nickname when 9 minutes 59 seconds have passed since the return")
        void acceptsJustBeforeLimit() {
            MemberResponse member = serviceAt(STARTED_AT.plus(JUST_BEFORE_LIMIT)).signUp(pending, null, NICKNAME);

            assertThat(member).isEqualTo(new MemberResponse(7L, null, NICKNAME, Role.MEMBER));
            verify(socialAccountMapper).insert(7L, SocialProvider.GOOGLE, SUBJECT);
        }

        @Test
        @DisplayName("should throw SOCIAL_SIGNUP_EXPIRED when exactly 10 minutes have passed since the return")
        void expiresAtLimit() {
            assertThatThrownBy(() -> serviceAt(STARTED_AT.plus(LIMIT)).signUp(pending, null, NICKNAME))
                    .isInstanceOf(BusinessException.class)
                    .extracting("code")
                    .isEqualTo(ErrorCode.SOCIAL_SIGNUP_EXPIRED);
            verify(memberMapper, never()).insert(any());
        }

        // 두 번 누른 요청 중 늦게 온 것. 먼저 온 것이 로그인하면서 기다리는 가입을 지웠다
        @Test
        @DisplayName("should return the current member when nothing is waiting and the visitor is already logged in")
        void returnsCurrentMember() {
            given(memberMapper.findById(3L)).willReturn(Optional.of(member(3L)));

            MemberResponse member = serviceAt(STARTED_AT).signUp(null, 3L, "다른이름");

            assertThat(member).isEqualTo(new MemberResponse(3L, null, NICKNAME, Role.MEMBER));
            verify(memberMapper, never()).insert(any());
        }
    }
}
