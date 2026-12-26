package com.livestream.member;

import java.time.Clock;
import java.time.Duration;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.oauth2.core.endpoint.OAuth2AuthorizationRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

@Service
class SocialLinkService {

    static final Duration RECENT_LOGIN_LIMIT = Duration.ofMinutes(10);

    @Autowired
    SocialLinkService(SocialClients clients, SocialAccountMapper socialAccountMapper, MemberMapper memberMapper,
                      MemberService memberService, TransactionTemplate transactionTemplate) {
        this(clients, socialAccountMapper, memberMapper, memberService, transactionTemplate, Clock.systemUTC());
    }

    SocialLinkService(SocialClients clients, SocialAccountMapper socialAccountMapper, MemberMapper memberMapper,
                      MemberService memberService, TransactionTemplate transactionTemplate, Clock clock) {
    }

    LinkedSocialAccounts linked(long memberId) {
        throw new UnsupportedOperationException("not implemented");
    }

    PendingSocialLogin begin(long memberId, SocialProvider provider, OAuth2AuthorizationRequest request,
                             IdentityProof proof) {
        throw new UnsupportedOperationException("not implemented");
    }

    void unlink(long memberId, SocialProvider provider, String currentSessionId, IdentityProof proof) {
        throw new UnsupportedOperationException("not implemented");
    }
}
