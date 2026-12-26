package com.livestream.member;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.security.oauth2.client.registration.ClientRegistration;
import org.springframework.security.oauth2.core.ClientAuthenticationMethod;

class SocialClientsTest {

    private static final String BASE_URL_KEY = "app.social.redirect-base-url";

    // 회사마다 id와 시크릿을 모두 넣는다
    private static MockEnvironment environmentWith(String... providers) {
        MockEnvironment environment = new MockEnvironment().withProperty(BASE_URL_KEY, "http://localhost:8000");
        for (String provider : providers) {
            environment.setProperty("app.social." + provider + ".client-id", provider + "-id");
            environment.setProperty("app.social." + provider + ".client-secret", provider + "-secret");
        }
        return environment;
    }

    @Nested
    @DisplayName("enabledProviders")
    class EnabledProviders {

        @Test
        @DisplayName("should list only GOOGLE when only the Google client id and secret are set")
        void listsGoogleOnly() {
            // application.yml은 넣지 않은 값을 빈 문자열로 채운다
            MockEnvironment environment = environmentWith("google")
                    .withProperty("app.social.kakao.client-id", "")
                    .withProperty("app.social.kakao.client-secret", "");

            assertThat(new SocialClients(environment).enabledProviders()).containsExactly(SocialProvider.GOOGLE);
        }

        @Test
        @DisplayName("should be empty and start without a redirect base url when no provider is configured")
        void isEmptyWithoutConfiguration() {
            assertThat(new SocialClients(new MockEnvironment().withProperty(BASE_URL_KEY, "")).enabledProviders())
                    .isEmpty();
        }

        @Test
        @DisplayName("should leave a provider out when only its client id is set")
        void leavesOutHalfConfiguredProvider() {
            MockEnvironment environment = environmentWith("google").withProperty("app.social.naver.client-id", "naver-id");

            assertThat(new SocialClients(environment).enabledProviders()).containsExactly(SocialProvider.GOOGLE);
        }
    }

    @Nested
    @DisplayName("get")
    class Get {

        private void assertAddresses(SocialProvider provider, String issuer, String authorization, String token,
                                     String keys) {
            ClientRegistration client = new SocialClients(environmentWith("google", "kakao", "naver")).get(provider);
            assertThat(client.getProviderDetails().getIssuerUri()).isEqualTo(issuer);
            assertThat(client.getProviderDetails().getAuthorizationUri()).isEqualTo(authorization);
            assertThat(client.getProviderDetails().getTokenUri()).isEqualTo(token);
            assertThat(client.getProviderDetails().getJwkSetUri()).isEqualTo(keys);
            String name = provider.name().toLowerCase();
            assertThat(client.getClientId()).isEqualTo(name + "-id");
            assertThat(client.getClientSecret()).isEqualTo(name + "-secret");
            assertThat(client.getClientAuthenticationMethod()).isEqualTo(ClientAuthenticationMethod.CLIENT_SECRET_POST);
            assertThat(client.getScopes()).containsExactly("openid");
            assertThat(client.getRedirectUri()).isEqualTo("http://localhost:8000/api/auth/social/" + name + "/callback");
        }

        @Test
        @DisplayName("should use the issuer and addresses fixed in the PRD when each provider is enabled")
        void usesFixedAddresses() {
            assertAddresses(SocialProvider.GOOGLE, "https://accounts.google.com",
                    "https://accounts.google.com/o/oauth2/v2/auth", "https://oauth2.googleapis.com/token",
                    "https://www.googleapis.com/oauth2/v3/certs");
            assertAddresses(SocialProvider.KAKAO, "https://kauth.kakao.com",
                    "https://kauth.kakao.com/oauth/authorize", "https://kauth.kakao.com/oauth/token",
                    "https://kauth.kakao.com/.well-known/jwks.json");
            assertAddresses(SocialProvider.NAVER, "https://nid.naver.com",
                    "https://nid.naver.com/oauth2/authorize", "https://nid.naver.com/oauth2/token",
                    "https://nid.naver.com/oauth2/jwks");
        }
    }

    @Nested
    @DisplayName("SocialClients")
    class Startup {

        @Test
        @DisplayName("should refuse to start when a provider is enabled and the redirect base url is blank")
        void refusesBlankRedirectBaseUrl() {
            MockEnvironment environment = environmentWith("google").withProperty(BASE_URL_KEY, " ");

            assertThatThrownBy(() -> new SocialClients(environment))
                    .isInstanceOf(IllegalStateException.class)
                    .hasMessageContaining("SOCIAL_REDIRECT_BASE_URL");
        }
    }
}
