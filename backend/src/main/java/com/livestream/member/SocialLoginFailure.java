package com.livestream.member;

// 화면 주소의 ?social= 값으로 소문자로 나간다
enum SocialLoginFailure {
    CANCELLED, EXPIRED, ALREADY_LINKED, SIGNUP_CLOSED, FAILED
}
