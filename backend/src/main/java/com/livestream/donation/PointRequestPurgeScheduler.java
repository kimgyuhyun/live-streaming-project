package com.livestream.donation;

import java.util.concurrent.TimeUnit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;

// 1시간마다 24시간 지난 요청 기록을 지운다(#74). 서버 2대가 다 돌려도 잠금을 잡은 한 대만 지운다(PointRequestPurger).
// app.scheduling.enabled=false면 띄우지 않는다(테스트 설정 — 지우기 테스트는 purge()를 직접 부른다)
@Configuration
@EnableScheduling
@ConditionalOnProperty(name = "app.scheduling.enabled", havingValue = "true", matchIfMissing = true)
class PointRequestPurgeScheduler {

    private static final Logger log = LoggerFactory.getLogger(PointRequestPurgeScheduler.class);

    private final PointRequestPurger purger;

    PointRequestPurgeScheduler(PointRequestPurger purger) {
        this.purger = purger;
    }

    // 실패는 남기고 다음 회차를 기다린다. 예외 메시지는 남기지 않는다(SQL 조각이 섞일 수 있다)
    @Scheduled(fixedRate = 1, timeUnit = TimeUnit.HOURS)
    void run() {
        try {
            purger.purge();
        } catch (RuntimeException e) {
            log.warn("요청 기록 지우기 실패 cause={}", e.getClass().getSimpleName());
        }
    }
}
