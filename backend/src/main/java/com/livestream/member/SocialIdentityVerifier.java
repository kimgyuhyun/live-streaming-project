package com.livestream.member;

import java.net.http.HttpClient;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.http.client.ClientHttpRequestFactory;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.http.converter.FormHttpMessageConverter;
import org.springframework.security.oauth2.client.authentication.OAuth2LoginAuthenticationToken;
import org.springframework.security.oauth2.client.endpoint.RestClientAuthorizationCodeTokenResponseClient;
import org.springframework.security.oauth2.client.http.OAuth2ErrorResponseErrorHandler;
import org.springframework.security.oauth2.client.oidc.authentication.OidcAuthorizationCodeAuthenticationProvider;
import org.springframework.security.oauth2.client.oidc.authentication.OidcIdTokenValidator;
import org.springframework.security.oauth2.client.registration.ClientRegistration;
import org.springframework.security.oauth2.core.DelegatingOAuth2TokenValidator;
import org.springframework.security.oauth2.core.OAuth2AuthenticationException;
import org.springframework.security.oauth2.core.endpoint.OAuth2AuthorizationExchange;
import org.springframework.security.oauth2.core.endpoint.OAuth2AuthorizationRequest;
import org.springframework.security.oauth2.core.endpoint.OAuth2AuthorizationResponse;
import org.springframework.security.oauth2.core.http.converter.OAuth2AccessTokenResponseHttpMessageConverter;
import org.springframework.security.oauth2.core.oidc.user.DefaultOidcUser;
import org.springframework.security.oauth2.jose.jws.SignatureAlgorithm;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtTimestampValidator;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestTemplate;

// 인가 코드를 토큰으로 바꾸고 ID 토큰을 확인한다(PRD member M5).
// state·nonce는 OidcAuthorizationCodeAuthenticationProvider가, 서명·발급자·대상·만료는 아래 해석기가 본다.
// 호출마다 연결 2초·응답 3초이고 다시 시도하지 않는다(인가 코드는 한 번만 쓸 수 있다).
// 서명 키까지 새로 읽으면 두 번 부르므로 전체 상한은 10초다
@Component
class SocialIdentityVerifier {

    private static final Duration CONNECT_TIMEOUT = Duration.ofSeconds(2);
    private static final Duration READ_TIMEOUT = Duration.ofSeconds(3);

    private final ClientHttpRequestFactory requestFactory = requestFactory();
    private final Map<String, JwtDecoder> decodersByRegistrationId = new ConcurrentHashMap<>();
    private final OidcAuthorizationCodeAuthenticationProvider provider;

    SocialIdentityVerifier() {
        // 회사의 사용자 정보 API를 부르지 않고 ID 토큰의 값만 쓴다
        provider = new OidcAuthorizationCodeAuthenticationProvider(tokenClient(),
                userRequest -> new DefaultOidcUser(List.of(), userRequest.getIdToken()));
        provider.setJwtDecoderFactory(client ->
                decodersByRegistrationId.computeIfAbsent(client.getRegistrationId(), id -> decoder(client)));
    }

    // ID 토큰의 sub(회사가 준 회원 번호)를 돌려준다. 어떤 실패든 SocialLoginFailedException이다
    String verify(ClientRegistration client, OAuth2AuthorizationRequest request, String code, String state) {
        OAuth2AuthorizationResponse response = OAuth2AuthorizationResponse.success(code)
                .redirectUri(client.getRedirectUri()).state(state).build();
        try {
            return provider.authenticate(new OAuth2LoginAuthenticationToken(client,
                    new OAuth2AuthorizationExchange(request, response))).getName();
        } catch (OAuth2AuthenticationException e) {
            throw failed(client, loggable(e.getError().getErrorCode()), e);
        } catch (RuntimeException e) {
            // 모양이 틀린 토큰 응답처럼 라이브러리가 자기 예외로 바꾸지 않는 것
            throw failed(client, "unexpected", e);
        }
    }

    private static SocialLoginFailedException failed(ClientRegistration client, String error, RuntimeException e) {
        Throwable root = e;
        while (root.getCause() != null) {
            root = root.getCause();
        }
        return new SocialLoginFailedException("provider=" + client.getRegistrationId().toUpperCase()
                + " error=" + error + " cause=" + root.getClass().getSimpleName());
    }

    // 오류 코드도 회사가 준 글자다. 표준 코드 모양일 때만 로그로 보낸다
    private static String loggable(String errorCode) {
        return errorCode.matches("[a-z_]{1,40}") ? errorCode : "other";
    }

    private static ClientHttpRequestFactory requestFactory() {
        JdkClientHttpRequestFactory factory = new JdkClientHttpRequestFactory(
                HttpClient.newBuilder().connectTimeout(CONNECT_TIMEOUT).build());
        factory.setReadTimeout(READ_TIMEOUT);
        return factory;
    }

    // 변환기와 오류 처리기는 라이브러리의 기본값과 같다. 시간 제한을 넣으려고 새로 만든다
    private RestClientAuthorizationCodeTokenResponseClient tokenClient() {
        RestClientAuthorizationCodeTokenResponseClient tokenClient = new RestClientAuthorizationCodeTokenResponseClient();
        tokenClient.setRestClient(RestClient.builder()
                .requestFactory(requestFactory)
                .messageConverters(converters -> {
                    converters.clear();
                    converters.add(new FormHttpMessageConverter());
                    converters.add(new OAuth2AccessTokenResponseHttpMessageConverter());
                })
                .defaultStatusHandler(new OAuth2ErrorResponseErrorHandler())
                .build());
        return tokenClient;
    }

    // 라이브러리의 해석기에는 시간 제한을 넣을 자리가 없어 직접 만든다. 확인 두 개를 빠뜨리지 않는다
    private JwtDecoder decoder(ClientRegistration client) {
        NimbusJwtDecoder decoder = NimbusJwtDecoder.withJwkSetUri(client.getProviderDetails().getJwkSetUri())
                .jwsAlgorithm(SignatureAlgorithm.RS256)
                .restOperations(new RestTemplate(requestFactory))
                .build();
        decoder.setJwtValidator(new DelegatingOAuth2TokenValidator<>(
                new JwtTimestampValidator(), new OidcIdTokenValidator(client)));
        return decoder;
    }
}
