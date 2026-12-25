package com.livestream.member;

import org.springframework.security.oauth2.client.registration.ClientRegistration;
import org.springframework.security.oauth2.core.endpoint.OAuth2AuthorizationRequest;
import org.springframework.stereotype.Component;

@Component
class SocialIdentityVerifier {

    String verify(ClientRegistration client, OAuth2AuthorizationRequest request, String code, String state) {
        throw new UnsupportedOperationException("not implemented");
    }
}
