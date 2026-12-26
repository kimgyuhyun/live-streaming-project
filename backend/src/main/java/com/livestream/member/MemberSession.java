package com.livestream.member;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpSession;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.context.SecurityContextRepository;
import org.springframework.stereotype.Component;

// 이메일 로그인과 소셜 로그인이 함께 쓰는 로그인 처리(PRD member M1·M5)
@Component
class MemberSession {

    static final String PENDING_SOCIAL_LOGIN = "pendingSocialLogin";
    static final String PENDING_SOCIAL_SIGN_UP = "pendingSocialSignUp";
    static final String LOGGED_IN_AT = "loggedInAt";

    private final SecurityContextRepository securityContextRepository;
    private final Duration idleTimeout;

    MemberSession(SecurityContextRepository securityContextRepository,
                  @Value("${spring.session.timeout}") Duration idleTimeout) {
        this.securityContextRepository = securityContextRepository;
        this.idleTimeout = idleTimeout;
    }

    // 로그인 전부터 있던 세션은 ID를 바꾼다. 공격자가 미리 받아 둔 세션 ID로 로그인되는 것(세션 고정)을 막는다
    void login(MemberResponse member, HttpServletRequest request, HttpServletResponse response) {
        if (request.getSession(false) != null) {
            request.changeSessionId();
        }

        LoginMember principal = new LoginMember(member.id(), member.role());
        SecurityContext context = SecurityContextHolder.createEmptyContext();
        context.setAuthentication(UsernamePasswordAuthenticationToken.authenticated(
                principal, null, List.of(new SimpleGrantedAuthority("ROLE_" + member.role().name()))));
        securityContextRepository.saveContext(context, request, response);

        // 소셜 로그인을 시작할 때 10분으로 줄인 세션일 수 있다
        HttpSession session = request.getSession();
        session.setMaxInactiveInterval((int) idleTimeout.toSeconds());
        session.setAttribute(LOGGED_IN_AT, Instant.now());
        session.removeAttribute(PENDING_SOCIAL_LOGIN);
        session.removeAttribute(PENDING_SOCIAL_SIGN_UP);
    }
}
