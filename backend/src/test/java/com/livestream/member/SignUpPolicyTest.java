package com.livestream.member;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

class SignUpPolicyTest {

    @Nested
    @DisplayName("isOpen")
    class IsOpen {

        @Test
        @DisplayName("should be true when the setting is true")
        void opensOnTrue() {
            assertThat(new SignUpPolicy("true").isOpen()).isTrue();
        }

        // 설정이 없으면 application.yml이 빈 문자열을 준다
        @Test
        @DisplayName("should be false when the setting is missing, blank or any other text")
        void staysClosedOtherwise() {
            assertThat(new SignUpPolicy("").isOpen()).isFalse();
            assertThat(new SignUpPolicy("  ").isOpen()).isFalse();
            assertThat(new SignUpPolicy("yes").isOpen()).isFalse();
        }
    }
}
