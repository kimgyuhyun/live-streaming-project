package com.livestream.donation;

import java.util.concurrent.TimeUnit;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;

// 원장 대조 주기(#80). 1시간마다 최근 움직인 계정, 새벽 4시(한국 시간)에 전체 계정
@Configuration
@EnableScheduling
@ConditionalOnProperty(name = "app.scheduling.enabled", havingValue = "true", matchIfMissing = true)
class PointLedgerReconcileScheduler {

    private final PointLedgerReconciler reconciler;

    PointLedgerReconcileScheduler(PointLedgerReconciler reconciler) {
        this.reconciler = reconciler;
    }

    @Scheduled(fixedRate = 1, timeUnit = TimeUnit.HOURS)
    void runRecent() {
        throw new UnsupportedOperationException("not implemented");
    }

    @Scheduled(cron = "0 0 4 * * *", zone = "Asia/Seoul")
    void runAll() {
        throw new UnsupportedOperationException("not implemented");
    }
}
