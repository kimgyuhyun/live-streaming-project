package com.livestream.common.redis;

import java.util.Set;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.session.config.SessionRepositoryCustomizer;
import org.springframework.session.data.redis.RedisIndexedSessionRepository;
import org.springframework.session.data.redis.RedisSessionMapper;

@Configuration
class SessionConfig {

    private static final Set<String> REQUIRED_KEYS = Set.of("creationTime", "lastAccessedTime", "maxInactiveInterval");

    // 필수 값이 빠진 세션은 없는 세션으로 읽는다. 세션 ID를 바꾸는 순간 옛 ID로 겹친 요청이 바뀐 값만 저장해 이런 조각을 남긴다.
    // 그대로 읽으면 예외가 나서, 그 쿠키를 가진 브라우저는 조각이 사라질 때까지 로그인도 하지 못한다
    @Bean
    SessionRepositoryCustomizer<RedisIndexedSessionRepository> readIncompleteSessionAsAbsent() {
        RedisSessionMapper mapper = new RedisSessionMapper();
        return repository -> repository.setRedisSessionMapper((sessionId, entries) ->
                entries.keySet().containsAll(REQUIRED_KEYS) ? mapper.apply(sessionId, entries) : null);
    }
}
