package com.livestream.member;

import java.util.Locale;

// 이름은 social_account.provider와 응답에, path()는 주소에 쓴다
enum SocialProvider {
    GOOGLE, KAKAO, NAVER;

    static SocialProvider fromPath(String path) {
        throw new UnsupportedOperationException("not implemented");
    }

    String path() {
        return name().toLowerCase(Locale.ROOT);
    }
}
