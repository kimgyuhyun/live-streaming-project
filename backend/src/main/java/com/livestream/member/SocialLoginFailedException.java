package com.livestream.member;

// 회사와의 확인이 실패했다. 회사가 준 문구, 요청 주소, 토큰이 로그에 남지 않게 원본 예외를 붙이지 않는다
class SocialLoginFailedException extends RuntimeException {

    SocialLoginFailedException(String message) {
        super(message);
    }
}
