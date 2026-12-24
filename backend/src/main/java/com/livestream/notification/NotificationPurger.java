package com.livestream.notification;

import java.time.Duration;
import java.util.concurrent.TimeUnit;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnProperty(name = "app.scheduling.enabled", havingValue = "true", matchIfMissing = true)
class NotificationPurger {
    private final NotificationMapper mapper;
    private final StringRedisTemplate redis;

    NotificationPurger(NotificationMapper mapper, StringRedisTemplate redis) {
        this.mapper = mapper;
        this.redis = redis;
    }

    @Scheduled(fixedRate = 1, timeUnit = TimeUnit.HOURS)
    void run() {
        // 같은 회차의 늦은 서버도 건너뛰도록 PointRequestPurger처럼 만료에 맡긴다.
        if (!Boolean.TRUE.equals(redis.opsForValue().setIfAbsent("notification:purge:lock", "1", Duration.ofMinutes(50)))) {
            return;
        }
        for (long id : mapper.findExpired(mapper.databaseNow().minusDays(30))) {
            // 묶음마다 커밋한다. 중간에 멈추면 남은 방송 기록으로 다음 회차가 이어 간다.
            while (mapper.deleteExpiredBatch(id) == 1000) {
                // 다음 묶음
            }
            mapper.deleteNotice(id);
        }
    }
}
