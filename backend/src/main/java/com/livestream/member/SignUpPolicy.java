package com.livestream.member;

import com.livestream.common.error.BusinessException;
import com.livestream.common.error.ErrorCode;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

// 회원가입을 받는지(PRD member M5). 이메일 가입과 소셜 첫 가입이 함께 따른다
// 문자열로 받는다. boolean으로 받으면 빈 값에서 가입이 막히는 대신 서버가 뜨지 않는다
@Component
class SignUpPolicy {

    private final boolean open;

    SignUpPolicy(@Value("${app.signup.enabled:}") String enabled) {
        this.open = "true".equals(enabled.strip());
    }

    boolean isOpen() {
        return open;
    }

    void requireOpen() {
        if (!open) {
            throw new BusinessException(ErrorCode.SIGNUP_CLOSED);
        }
    }
}
