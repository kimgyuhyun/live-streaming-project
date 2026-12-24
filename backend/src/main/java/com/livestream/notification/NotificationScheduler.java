package com.livestream.notification;

import java.util.concurrent.TimeUnit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler;

@Configuration(proxyBeanMethods = false)
@EnableScheduling
@ConditionalOnProperty(name = "app.scheduling.enabled", havingValue = "true", matchIfMissing = true)
class NotificationScheduler {
    private static final Logger log = LoggerFactory.getLogger(NotificationScheduler.class);
    private final NotificationMapper mapper;
    private final NotificationService service;
    private final NotificationPublisher publisher;

    NotificationScheduler(NotificationMapper mapper, NotificationService service,
                          NotificationPublisher publisher) {
        this.mapper = mapper;
        this.service = service;
        this.publisher = publisher;
    }

    @Bean(defaultCandidate = false)
    ThreadPoolTaskScheduler notificationTaskScheduler() {
        var scheduler = new ThreadPoolTaskScheduler();
        scheduler.setPoolSize(1);
        scheduler.setThreadNamePrefix("notification-");
        return scheduler;
    }

    @Scheduled(fixedRate = 3, timeUnit = TimeUnit.SECONDS, scheduler = "notificationTaskScheduler")
    void run() {
        for (long id : mapper.findPending(mapper.databaseNow().minusMinutes(10))) {
            long start = System.nanoTime();
            try {
                int count = service.create(id);
                log.info("방송 시작 알림 broadcastId={} count={} elapsedMs={}",
                        id, count, TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start));
                // 커밋한 뒤다. 발행 실패는 publish가 따로 기록하고 이 회차를 멈추지 않는다
                if (count > 0) {
                    publisher.publish(id);
                }
            } catch (DuplicateKeyException duplicate) {
                // 다른 서버가 같은 방송의 알림을 이미 만들었다.
                log.debug("방송 시작 알림 중복 broadcastId={}", id);
            } catch (RuntimeException failure) {
                // 이 방송은 다음 회차가 다시 시도한다. 다른 방송은 계속 처리한다.
                log.error("방송 시작 알림 생성 실패 broadcastId={}", id, failure);
            }
        }
    }
}
