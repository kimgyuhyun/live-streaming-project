package com.livestream;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.core.env.ConfigurableEnvironment;
import org.springframework.core.env.PropertySource;

@SpringBootTest
@Import(TestcontainersConfiguration.class)
class LiveStreamingApplicationTests {

    @Autowired
    ConfigurableEnvironment environment;

    @Test
    void contextLoads() {
    }

    // 루트·backend/의 .env에는 실제 PortOne 키 같은 값이 있을 수 있다. 테스트 값이 그 파일에 따라 달라지지 않게 한다.
    // .env가 없는 클론에서는 무엇을 막는지 드러나지 않는다 — 확인하려면 .env를 두고 돌린다
    @Test
    @DisplayName("should not load .env into the test environment")
    void doesNotLoadDotEnv() {
        assertThat(environment.getPropertySources().stream().map(PropertySource::getName))
                .noneMatch(name -> name.contains(".env"));
    }
}
