package com.livestream.common.security;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

class SecurityConfigTest {

    @Nested
    @DisplayName("passwordEncoder")
    class PasswordEncoderBean {

        // 통합 테스트는 가벼운 인코더(FastPasswordEncoderConfiguration)로 돌아, 운영 강도가 낮아져도 알려 주지 않는다
        @Test
        @DisplayName("should hash passwords with bcrypt cost 10 when the production encoder is used")
        void usesBcryptCostTen() {
            assertThat(new SecurityConfig().passwordEncoder().encode("abcd1234")).startsWith("$2a$10$");
        }
    }
}
