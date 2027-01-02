package com.livestream.channel;

import jakarta.annotation.PreDestroy;
import java.time.Duration;
import java.util.Queue;
import java.util.Set;
import java.util.concurrent.ConcurrentLinkedQueue;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.TaskScheduler;
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler;

// 재발급 때 키 확인은 끝났지만 송출을 시작하지 않은 연결을 나중에 한 번 더 확인한다(PRD channel 재발급 순서)
@Configuration(proxyBeanMethods = false)
class PublisherRecheckScheduler {

    // MediaMTX의 읽기 제한(mediamtx.yml의 readTimeout, 10초)보다 길어야 한다. 제한은 연결이 생긴 때부터 세고 송출을 시작하기 전에는
    // 늘어나지 않으므로, 12초 뒤에는 재발급 때 시작 전이던 연결이 송출 중이거나 이미 닫혔다.
    // readTimeout을 늘리면 함께 늘린다
    static final Duration DELAY = Duration.ofSeconds(12);

    private static final Logger log = LoggerFactory.getLogger(PublisherRecheckScheduler.class);

    private final PublisherDisconnector publisherDisconnector;
    private final TaskScheduler taskScheduler;
    // 아직 끝나지 않은 확인의 채널 ID. 같은 채널을 잇달아 재발급하면 여러 번 들어간다
    private final Queue<Long> pendingChannelIds = new ConcurrentLinkedQueue<>();

    PublisherRecheckScheduler(PublisherDisconnector publisherDisconnector,
                              @Qualifier("publisherRecheckTaskScheduler") TaskScheduler taskScheduler) {
        this.publisherDisconnector = publisherDisconnector;
        this.taskScheduler = taskScheduler;
    }

    // 이름 없는 기존 주기 작업에는 Spring Boot가 구성한 기본 스케줄러를 사용한다.
    // 이 클래스의 생성자가 받는 빈이라 static으로 둔다
    @Bean(defaultCandidate = false)
    static ThreadPoolTaskScheduler publisherRecheckTaskScheduler() {
        var scheduler = new ThreadPoolTaskScheduler();
        scheduler.setPoolSize(1);
        scheduler.setThreadNamePrefix("publisher-recheck-");
        return scheduler;
    }

    void schedule(long channelId, Set<String> connectionIds) {
        pendingChannelIds.add(channelId);
        taskScheduler.schedule(() -> recheck(channelId, connectionIds),
                taskScheduler.getClock().instant().plus(DELAY));
    }

    // 예외 메시지는 남기지 않는다. 이유는 StreamKeyService.disconnectPublisher와 같다
    private void recheck(long channelId, Set<String> connectionIds) {
        try {
            publisherDisconnector.disconnect(channelId, connectionIds);
        } catch (RuntimeException e) {
            log.warn("재발급 뒤 두 번째 연결 확인에 실패했다 channelId={} cause={}", channelId, e.getClass().getSimpleName());
        } finally {
            pendingChannelIds.remove(channelId);
        }
    }

    // 남은 확인을 기다리지 않는다. 이 로그가 남은 채널은 키를 한 번 더 재발급하면 된다
    @PreDestroy
    void warnUnfinished() {
        if (!pendingChannelIds.isEmpty()) {
            log.warn("재발급 뒤 두 번째 연결 확인을 하지 못하고 종료한다 channelIds={}", pendingChannelIds);
        }
    }
}
