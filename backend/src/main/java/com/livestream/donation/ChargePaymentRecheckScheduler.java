package com.livestream.donation;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler;

@Configuration(proxyBeanMethods = false)
@EnableScheduling
@ConditionalOnProperty(name = "app.scheduling.enabled", havingValue = "true", matchIfMissing = true)
class ChargePaymentRecheckScheduler {

    private final ChargePaymentMapper payments;
    private final ChargePaymentRechecker rechecker;

    ChargePaymentRecheckScheduler(ChargePaymentMapper payments, ChargePaymentRechecker rechecker) {
        this.payments = payments;
        this.rechecker = rechecker;
    }

    @Bean(defaultCandidate = false)
    ThreadPoolTaskScheduler chargePaymentTaskScheduler() {
        var scheduler = new ThreadPoolTaskScheduler();
        scheduler.setPoolSize(1);
        scheduler.setThreadNamePrefix("charge-payment-recheck-");
        return scheduler;
    }

    @Scheduled(cron = "0 * * * * *", scheduler = "chargePaymentTaskScheduler")
    void run() {
        rechecker.recheck(payments.databaseNow());
    }
}
