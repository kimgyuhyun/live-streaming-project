package com.livestream.member;

import java.util.List;
import java.util.Map;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.env.Environment;
import org.springframework.security.oauth2.client.registration.ClientRegistration;
import org.springframework.stereotype.Component;

@Component
class SocialClients {

    record Addresses(String issuer, String authorization, String token, String jwks) {
    }

    @Autowired
    SocialClients(Environment environment) {
    }

    // 테스트가 가짜 회사 서버의 주소를 넣는다
    SocialClients(Environment environment, Map<SocialProvider, Addresses> addresses) {
    }

    List<SocialProvider> enabledProviders() {
        throw new UnsupportedOperationException("not implemented");
    }

    ClientRegistration get(SocialProvider provider) {
        throw new UnsupportedOperationException("not implemented");
    }
}
