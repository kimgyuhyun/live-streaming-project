package com.livestream.member;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.security.oauth2.client.registration.ClientRegistration;
import org.springframework.security.oauth2.core.endpoint.OAuth2AuthorizationRequest;

class SocialIdentityVerifierTest {

    @Nested
    @DisplayName("verify")
    class Verify {

        @Test
        @DisplayName("should send the client secret and the code verifier in one token request body when a code is exchanged")
        void sendsSecretAndVerifierInBody() {
            FakeSocialCompany company = FakeSocialCompany.INSTANCE;
            ClientRegistration client = company.clients(SocialProvider.GOOGLE).get(SocialProvider.GOOGLE);
            OAuth2AuthorizationRequest request = OAuth2AuthorizationRequest.authorizationCode()
                    .clientId(client.getClientId())
                    .authorizationUri(client.getProviderDetails().getAuthorizationUri())
                    .redirectUri(client.getRedirectUri())
                    .scope("openid")
                    .state("state-1")
                    .attributes(Map.of("nonce", "raw-nonce", "code_verifier", "verifier-value"))
                    .build();
            // 회사에는 nonce의 SHA-256(base64url)을 보내고, ID 토큰도 그 값을 담는다
            String code = company.approve(SocialProvider.GOOGLE, "subject-1", "LF0QeTgFOiJ18CLBU8mnH2XuB3VLi8pUPul6DDzGaZA");

            String subject = new SocialIdentityVerifier().verify(client, request, code, "state-1");

            assertThat(subject).isEqualTo("subject-1");
            assertThat(company.tokenRequestBodiesOf(code)).singleElement().asString()
                    .contains("client_secret=test-client-secret-value", "client_id=test-client-id",
                            "code_verifier=verifier-value", "grant_type=authorization_code");
        }
    }
}
