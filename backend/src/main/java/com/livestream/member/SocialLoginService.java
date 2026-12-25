package com.livestream.member;

import java.time.Clock;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.oauth2.core.endpoint.OAuth2AuthorizationRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

@Service
class SocialLoginService {

    @Autowired
    SocialLoginService(SocialClients clients, SocialIdentityVerifier verifier, SocialAccountMapper socialAccountMapper,
                       MemberMapper memberMapper, SignUpPolicy signUpPolicy, TransactionTemplate transactionTemplate) {
        this(clients, verifier, socialAccountMapper, memberMapper, signUpPolicy, transactionTemplate, Clock.systemUTC());
    }

    SocialLoginService(SocialClients clients, SocialIdentityVerifier verifier, SocialAccountMapper socialAccountMapper,
                       MemberMapper memberMapper, SignUpPolicy signUpPolicy, TransactionTemplate transactionTemplate,
                       Clock clock) {
    }

    SocialLoginOptions options() {
        throw new UnsupportedOperationException("not implemented");
    }

    PendingSocialLogin begin(SocialProvider provider, OAuth2AuthorizationRequest request) {
        throw new UnsupportedOperationException("not implemented");
    }

    SocialCallbackResult complete(PendingSocialLogin pending, String code, String state, String error) {
        throw new UnsupportedOperationException("not implemented");
    }

    MemberResponse signUp(PendingSocialSignUp pending, Long loggedInMemberId, String nickname) {
        throw new UnsupportedOperationException("not implemented");
    }
}
