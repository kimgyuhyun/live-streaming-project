package com.livestream.member;

import com.livestream.common.error.BusinessException;
import com.livestream.common.error.ErrorCode;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.env.Environment;
import org.springframework.security.oauth2.client.registration.ClientRegistration;
import org.springframework.security.oauth2.client.web.DefaultOAuth2AuthorizationRequestResolver;
import org.springframework.security.oauth2.client.web.OAuth2AuthorizationRequestResolver;
import org.springframework.security.oauth2.core.AuthorizationGrantType;
import org.springframework.security.oauth2.core.ClientAuthenticationMethod;
import org.springframework.security.oauth2.core.oidc.OidcScopes;
import org.springframework.stereotype.Component;

// 켜진 회사의 목록(PRD member M5). 등록 값 두 개가 모두 있는 회사만 켠다.
// 회사 주소는 설정으로 덮지 못하게 여기에만 적는다. 잘못 넣으면 시크릿이 다른 곳으로 간다.
// ClientRegistrationRepository 빈으로 내놓지 않는다. 내놓으면 Spring Boot가 쓰지 않는 소셜 로그인 빈을 더 만든다
@Component
class SocialClients {

    record Addresses(String issuer, String authorization, String token, String jwks) {
    }

    // 2026-12-24에 각 회사의 {발급자}/.well-known/openid-configuration에서 읽은 값
    private static final Map<SocialProvider, Addresses> ADDRESSES = Map.of(
            SocialProvider.GOOGLE, new Addresses("https://accounts.google.com",
                    "https://accounts.google.com/o/oauth2/v2/auth",
                    "https://oauth2.googleapis.com/token",
                    "https://www.googleapis.com/oauth2/v3/certs"),
            SocialProvider.KAKAO, new Addresses("https://kauth.kakao.com",
                    "https://kauth.kakao.com/oauth/authorize",
                    "https://kauth.kakao.com/oauth/token",
                    "https://kauth.kakao.com/.well-known/jwks.json"),
            SocialProvider.NAVER, new Addresses("https://nid.naver.com",
                    "https://nid.naver.com/oauth2/authorize",
                    "https://nid.naver.com/oauth2/token",
                    "https://nid.naver.com/oauth2/jwks"));

    private final Map<SocialProvider, ClientRegistration> registrations = new EnumMap<>(SocialProvider.class);

    @Autowired
    SocialClients(Environment environment) {
        this(environment, ADDRESSES);
    }

    // 테스트가 가짜 회사 서버의 주소를 넣는다
    SocialClients(Environment environment, Map<SocialProvider, Addresses> addresses) {
        String redirectBaseUrl = environment.getProperty("app.social.redirect-base-url", "");
        for (SocialProvider provider : SocialProvider.values()) {
            String clientId = environment.getProperty("app.social." + provider.path() + ".client-id", "");
            String clientSecret = environment.getProperty("app.social." + provider.path() + ".client-secret", "");
            if (clientId.isBlank() || clientSecret.isBlank()) {
                continue;
            }
            if (redirectBaseUrl.isBlank()) {
                throw new IllegalStateException("소셜 로그인을 켜려면 SOCIAL_REDIRECT_BASE_URL이 필요합니다");
            }
            registrations.put(provider,
                    registration(provider, addresses.get(provider), clientId, clientSecret, redirectBaseUrl));
        }
    }

    List<SocialProvider> enabledProviders() {
        return List.copyOf(registrations.keySet());
    }

    ClientRegistration get(SocialProvider provider) {
        ClientRegistration registration = registrations.get(provider);
        if (registration == null) {
            throw new BusinessException(ErrorCode.SOCIAL_PROVIDER_NOT_FOUND);
        }
        return registration;
    }

    // state·nonce·PKCE 값을 만들어 이동할 주소를 채운다. 회사를 직접 넘겨 부르므로 주소로 찾는 두 번째 인자는 쓰이지 않는다
    OAuth2AuthorizationRequestResolver requestResolver() {
        return new DefaultOAuth2AuthorizationRequestResolver(
                registrationId -> get(SocialProvider.fromPath(registrationId)), "/api/auth/social");
    }

    // 돌아오는 주소는 고정한다. 요청의 Host로 만들지 않는다
    private static ClientRegistration registration(SocialProvider provider, Addresses addresses, String clientId,
                                                   String clientSecret, String redirectBaseUrl) {
        return ClientRegistration.withRegistrationId(provider.path())
                .clientId(clientId)
                .clientSecret(clientSecret)
                .clientAuthenticationMethod(ClientAuthenticationMethod.CLIENT_SECRET_POST)
                .authorizationGrantType(AuthorizationGrantType.AUTHORIZATION_CODE)
                .clientSettings(ClientRegistration.ClientSettings.builder().requireProofKey(true).build())
                .scope(OidcScopes.OPENID)
                .redirectUri(redirectBaseUrl + "/api/auth/social/" + provider.path() + "/callback")
                .issuerUri(addresses.issuer())
                .authorizationUri(addresses.authorization())
                .tokenUri(addresses.token())
                .jwkSetUri(addresses.jwks())
                .build();
    }
}
