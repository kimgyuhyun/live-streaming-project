package com.livestream.member;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

import com.livestream.common.error.BusinessException;
import com.livestream.common.error.ErrorCode;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.security.oauth2.core.endpoint.OAuth2AuthorizationRequest;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

// 시간이 갈리는 지점만 본다. 비밀번호 확인·잠금·세션은 SocialLinkIntegrationTest가 본다
class SocialLinkServiceTest {

    private static final Instant LOGGED_IN_AT = Instant.parse("2026-12-26T00:00:00Z");
    private static final Duration JUST_BEFORE_LIMIT = Duration.ofMinutes(9).plusSeconds(59);
    private static final Duration LIMIT = Duration.ofMinutes(10);
    private static final long MEMBER_ID = 3L;
    private static final String IP = "10.0.0.1";
    private static final OAuth2AuthorizationRequest REQUEST = OAuth2AuthorizationRequest.authorizationCode()
            .clientId("id").authorizationUri("http://a.example").redirectUri("http://b.example").scope("openid")
            .state("state-1").build();

    private SocialAccountMapper socialAccountMapper;
    private MemberMapper memberMapper;
    private MemberService memberService;

    @BeforeEach
    void setUp() {
        socialAccountMapper = mock(SocialAccountMapper.class);
        memberMapper = mock(MemberMapper.class);
        memberService = mock(MemberService.class);
    }

    private SocialLinkService serviceAt(Instant now) {
        return new SocialLinkService(
                FakeSocialCompany.INSTANCE.clients(SocialProvider.GOOGLE, SocialProvider.KAKAO), socialAccountMapper,
                memberMapper, memberService, new TransactionTemplate(mock(PlatformTransactionManager.class)),
                Clock.fixed(now, ZoneOffset.UTC));
    }

    private Member givenMember(String email, String passwordHash) {
        Member member = new Member(email, passwordHash, "시청자1", Role.MEMBER);
        member.setId(MEMBER_ID);
        given(memberMapper.findById(MEMBER_ID)).willReturn(Optional.of(member));
        given(memberMapper.findByIdForUpdate(MEMBER_ID)).willReturn(Optional.of(member));
        return member;
    }

    @Nested
    @DisplayName("begin")
    class Begin {

        private PendingSocialLogin beginAt(Instant now, Instant loggedInAt) {
            return serviceAt(now).begin(MEMBER_ID, SocialProvider.KAKAO, REQUEST,
                    new IdentityProof(null, loggedInAt, IP));
        }

        @Test
        @DisplayName("should accept a member without a password when 9 minutes 59 seconds have passed since login")
        void acceptsJustBeforeLimit() {
            givenMember(null, null);
            Instant now = LOGGED_IN_AT.plus(JUST_BEFORE_LIMIT);

            assertThat(beginAt(now, LOGGED_IN_AT))
                    .isEqualTo(new PendingSocialLogin(SocialProvider.KAKAO, REQUEST, now, MEMBER_ID));
        }

        @Test
        @DisplayName("should throw RECENT_LOGIN_REQUIRED when exactly 10 minutes have passed since login")
        void rejectsAtLimit() {
            givenMember(null, null);

            assertThatThrownBy(() -> beginAt(LOGGED_IN_AT.plus(LIMIT), LOGGED_IN_AT))
                    .isInstanceOf(BusinessException.class).extracting("code")
                    .isEqualTo(ErrorCode.RECENT_LOGIN_REQUIRED);
        }

        @Test
        @DisplayName("should throw RECENT_LOGIN_REQUIRED when the login time is unknown")
        void rejectsUnknownLoginTime() {
            givenMember(null, null);

            assertThatThrownBy(() -> beginAt(LOGGED_IN_AT, null))
                    .isInstanceOf(BusinessException.class).extracting("code")
                    .isEqualTo(ErrorCode.RECENT_LOGIN_REQUIRED);
        }

        @Test
        @DisplayName("should accept a member with a password when the password is correct and the login was days ago")
        void ignoresLoginTimeWithPassword() {
            Member member = givenMember("a@example.com", "hash");
            Instant now = LOGGED_IN_AT.plus(Duration.ofDays(3));

            PendingSocialLogin pending = serviceAt(now).begin(MEMBER_ID, SocialProvider.KAKAO, REQUEST,
                    new IdentityProof("abcd1234", LOGGED_IN_AT, IP));

            assertThat(pending).isEqualTo(new PendingSocialLogin(SocialProvider.KAKAO, REQUEST, now, MEMBER_ID));
            verify(memberService).confirmPassword(member, "abcd1234", IP);
        }
    }

    @Nested
    @DisplayName("unlink")
    class Unlink {

        @Test
        @DisplayName("should throw RECENT_LOGIN_REQUIRED and keep the link when exactly 10 minutes have passed since login")
        void rejectsAtLimit() {
            givenMember(null, null);
            given(socialAccountMapper.findProviders(MEMBER_ID))
                    .willReturn(List.of(SocialProvider.GOOGLE, SocialProvider.KAKAO));

            assertThatThrownBy(() -> serviceAt(LOGGED_IN_AT.plus(LIMIT)).unlink(MEMBER_ID, SocialProvider.GOOGLE,
                    "session-1", new IdentityProof(null, LOGGED_IN_AT, IP)))
                    .isInstanceOf(BusinessException.class).extracting("code")
                    .isEqualTo(ErrorCode.RECENT_LOGIN_REQUIRED);
            verify(socialAccountMapper, never()).delete(anyLong(), any());
        }
    }
}
