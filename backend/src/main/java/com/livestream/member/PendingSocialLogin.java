package com.livestream.member;

import java.io.Serializable;
import java.time.Instant;
import org.springframework.security.oauth2.core.endpoint.OAuth2AuthorizationRequest;

// 회사 로그인 화면에 다녀오는 동안 세션에 둔다. request에 state·nonce·PKCE 값이 있다.
// linkMemberId는 연결을 시작한 회원이고, null이면 로그인이 목적이다
record PendingSocialLogin(SocialProvider provider, OAuth2AuthorizationRequest request, Instant startedAt,
                          Long linkMemberId) implements Serializable {
}
