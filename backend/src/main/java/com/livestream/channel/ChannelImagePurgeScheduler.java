package com.livestream.channel;

import java.util.concurrent.TimeUnit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;

// 1시간마다 쓰지 않는 이미지 파일을 지운다(#177). 서버 2대가 다 돌려도 잠금을 잡은 한 대만 지운다(ChannelImagePurger).
// app.scheduling.enabled=false면 띄우지 않는다(테스트 설정 — 지우기 테스트는 purge()를 직접 부른다)
@Configuration
@EnableScheduling
@ConditionalOnProperty(name = "app.scheduling.enabled", havingValue = "true", matchIfMissing = true)
class ChannelImagePurgeScheduler {

    private static final Logger log = LoggerFactory.getLogger(ChannelImagePurgeScheduler.class);

    private final ChannelImagePurger purger;

    ChannelImagePurgeScheduler(ChannelImagePurger purger) {
        this.purger = purger;
    }

    // 실패는 남기고 다음 회차를 기다린다. 예외 메시지는 남기지 않는다(SQL 조각이 섞일 수 있다)
    @Scheduled(fixedRate = 1, timeUnit = TimeUnit.HOURS)
    void run() {
        try {
            purger.purge();
        } catch (RuntimeException e) {
            log.warn("채널 이미지 정리 실패 cause={}", e.getClass().getSimpleName());
        }
    }
}
