package com.livestream.member;

import com.livestream.common.error.BusinessException;
import com.livestream.common.error.ErrorCode;
import java.util.Arrays;
import java.util.Locale;

// 이름은 social_account.provider와 응답에, path()는 주소에 쓴다
enum SocialProvider {
    GOOGLE, KAKAO, NAVER;

    static SocialProvider fromPath(String path) {
        return Arrays.stream(values()).filter(provider -> provider.path().equals(path)).findFirst()
                .orElseThrow(() -> new BusinessException(ErrorCode.SOCIAL_PROVIDER_NOT_FOUND));
    }

    String path() {
        return name().toLowerCase(Locale.ROOT);
    }
}
