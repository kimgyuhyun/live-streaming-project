package com.livestream;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Primary;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;

// 테스트에서만 BCrypt를 가장 낮은 강도로 돌린다. 운영 강도 10은 한 번에 약 60ms이고, 전체 테스트는 회원을 1,000명 가까이 만든다.
// @TestConfiguration이 아니라 @Configuration이라 컴포넌트 스캔에 걸린다. 그래서 모든 @SpringBootTest와,
// SpringApplicationBuilder로 직접 띄우는 두 번째 서버가 따로 @Import하지 않아도 같은 인코더를 쓴다.
// 해시하는 동안 요청이 겹치는 것을 보는 동시성 테스트는 이 빈 대신 new BCryptPasswordEncoder()를 쓴다.
// 운영 강도는 SecurityConfigTest가 지킨다
@Configuration
class FastPasswordEncoderConfiguration {

    @Bean
    @Primary
    PasswordEncoder fastPasswordEncoder() {
        return new BCryptPasswordEncoder(4);
    }
}
