package com.livestream.member;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.stereotype.Component;

@Component
class MemberSession {

    static final String PENDING_SOCIAL_LOGIN = "pendingSocialLogin";
    static final String PENDING_SOCIAL_SIGN_UP = "pendingSocialSignUp";
    static final String LOGGED_IN_AT = "loggedInAt";

    void login(MemberResponse member, HttpServletRequest request, HttpServletResponse response) {
        throw new UnsupportedOperationException("not implemented");
    }
}
