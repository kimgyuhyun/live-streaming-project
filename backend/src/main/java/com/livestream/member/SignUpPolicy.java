package com.livestream.member;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

@Component
class SignUpPolicy {

    SignUpPolicy(@Value("${app.signup.enabled:}") String enabled) {
    }

    boolean isOpen() {
        throw new UnsupportedOperationException("not implemented");
    }

    void requireOpen() {
        throw new UnsupportedOperationException("not implemented");
    }
}
