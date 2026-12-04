package com.livestream.broadcast;

import java.util.concurrent.TimeUnit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler;

@Configuration(proxyBeanMethods = false)
@EnableScheduling
@ConditionalOnProperty(name = "app.scheduling.enabled", havingValue = "true", matchIfMissing = true)
class ThumbnailScheduler {

    private static final Logger log = LoggerFactory.getLogger(ThumbnailScheduler.class);

    private final ThumbnailRound thumbnailRound;

    ThumbnailScheduler(ThumbnailRound thumbnailRound) {
        this.thumbnailRound = thumbnailRound;
    }

    // 이름 없는 기존 주기 작업에는 Spring Boot가 구성한 기본 스케줄러를 사용한다.
    @Bean(defaultCandidate = false)
    ThreadPoolTaskScheduler thumbnailTaskScheduler() {
        var scheduler = new ThreadPoolTaskScheduler();
        scheduler.setPoolSize(1);
        scheduler.setThreadNamePrefix("thumbnail-round-");
        return scheduler;
    }

    @Scheduled(fixedDelay = 10, timeUnit = TimeUnit.SECONDS, scheduler = "thumbnailTaskScheduler")
    void run() {
        try {
            thumbnailRound.run();
        } catch (RuntimeException ex) {
            log.warn("썸네일 회차 실패 cause={}", ex.getClass().getSimpleName());
        }
    }
}
