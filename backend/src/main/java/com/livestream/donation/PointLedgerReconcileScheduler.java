package com.livestream.donation;

import java.util.concurrent.TimeUnit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;

// 원장 대조 주기(#80). 1시간마다 최근 움직인 계정, 새벽 4시(한국 시간)에 전체 계정. 서버 2대가 다 돌려도
// 잠금을 잡은 한 대만 본다(PointLedgerReconciler).
// app.scheduling.enabled=false면 띄우지 않는다(테스트 설정 — 대조 테스트는 reconcileRecent()·reconcileAll()을 직접 부른다)
@Configuration
@EnableScheduling
@ConditionalOnProperty(name = "app.scheduling.enabled", havingValue = "true", matchIfMissing = true)
class PointLedgerReconcileScheduler {

    private static final Logger log = LoggerFactory.getLogger(PointLedgerReconcileScheduler.class);

    private final PointLedgerReconciler reconciler;

    PointLedgerReconcileScheduler(PointLedgerReconciler reconciler) {
        this.reconciler = reconciler;
    }

    // 실패는 남기고 다음 회차를 기다린다. 예외 메시지는 남기지 않는다(SQL 조각이 섞일 수 있다)
    @Scheduled(fixedRate = 1, timeUnit = TimeUnit.HOURS)
    void runRecent() {
        try {
            reconciler.reconcileRecent();
        } catch (RuntimeException e) {
            log.warn("원장 대조 실패 cause={}", e.getClass().getSimpleName());
        }
    }

    @Scheduled(cron = "0 0 4 * * *", zone = "Asia/Seoul")
    void runAll() {
        try {
            reconciler.reconcileAll();
        } catch (RuntimeException e) {
            log.warn("원장 대조 실패 cause={}", e.getClass().getSimpleName());
        }
    }
}
