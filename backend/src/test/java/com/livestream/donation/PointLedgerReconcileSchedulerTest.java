package com.livestream.donation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.io.IOException;
import java.util.Optional;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.autoconfigure.task.TaskSchedulingAutoConfiguration;
import org.springframework.boot.env.YamlPropertySourceLoader;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.core.io.ClassPathResource;
import org.springframework.scheduling.annotation.Scheduled;

// 원장 대조 주기(#80). 스케줄러 스레드 수는 실제 application.yml 값을 읽어 넣는다(PRD 작은 결정 "스케줄러 스레드")
class PointLedgerReconcileSchedulerTest {

    // 방송 대조(1분) 자리. 기다리지 않게 짧은 주기로 돈다
    static class OtherJob {
        static final AtomicInteger runs = new AtomicInteger();

        @Scheduled(fixedDelay = 200, timeUnit = TimeUnit.MILLISECONDS)
        void run() {
            runs.incrementAndGet();
        }
    }

    private static String schedulingPoolSize() throws IOException {
        return String.valueOf(new YamlPropertySourceLoader()
                .load("main", new ClassPathResource("application.yml")).get(0)
                .getProperty("spring.task.scheduling.pool.size"));
    }

    @Nested
    @DisplayName("runRecent")
    class RunRecent {

        @Test
        @DisplayName("should run another scheduled job on time while the hourly reconciliation is held for 30 seconds")
        void otherJobRunsWhileHeld() throws Exception {
            CountDownLatch held = new CountDownLatch(1);
            CountDownLatch release = new CountDownLatch(1);
            PointLedgerReconciler reconciler = mock(PointLedgerReconciler.class);
            when(reconciler.reconcileRecent()).thenAnswer(invocation -> {
                held.countDown();
                release.await(30, TimeUnit.SECONDS);
                return Optional.empty();
            });

            new ApplicationContextRunner()
                    .withConfiguration(AutoConfigurations.of(TaskSchedulingAutoConfiguration.class))
                    .withPropertyValues("spring.task.scheduling.pool.size=" + schedulingPoolSize())
                    .withBean(PointLedgerReconciler.class, () -> reconciler)
                    .withUserConfiguration(PointLedgerReconcileScheduler.class, OtherJob.class)
                    .run(context -> {
                        try {
                            if (!held.await(5, TimeUnit.SECONDS)) {
                                throw new AssertionError("원장 대조가 시작되지 않았다");
                            }
                            int runsWhenHeld = OtherJob.runs.get();
                            Thread.sleep(2_000);

                            // 원장 대조가 붙잡힌 2초 동안 200ms 주기 작업이 돌았는지
                            assertThat(OtherJob.runs.get() - runsWhenHeld).isGreaterThanOrEqualTo(3);
                        } finally {
                            release.countDown();
                        }
                    });
        }

        @Test
        @ExtendWith(OutputCaptureExtension.class)
        @DisplayName("should log a warning with only the exception type when the hourly reconciliation fails")
        void logsOnlyExceptionType(CapturedOutput output) {
            PointLedgerReconciler reconciler = mock(PointLedgerReconciler.class);
            when(reconciler.reconcileRecent())
                    .thenThrow(new IllegalStateException("ORA-00942 SELECT balance FROM point_account"));

            new PointLedgerReconcileScheduler(reconciler).runRecent();

            assertThat(output.getOut().lines().filter(line -> line.contains("원장 대조 실패")))
                    .singleElement()
                    .satisfies(line -> assertThat(line).matches(".*\\sWARN\\s.*원장 대조 실패 cause=IllegalStateException$"));
        }
    }
}
