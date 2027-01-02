package com.livestream.video;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.CALLS_REAL_METHODS;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.time.Duration;
import java.util.Optional;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.dao.TransientDataAccessResourceException;

class VideoWorkerTest {

    // 1분 간격으로 예약한 작업을 1밀리초 간격으로 돌린다. 예외가 났을 때의 동작은 실제 실행기 그대로다
    private static class FastScheduler extends ScheduledThreadPoolExecutor {
        private Duration requestedDelay;
        private Duration requestedPeriod;

        FastScheduler() {
            super(1);
        }

        @Override
        public ScheduledFuture<?> scheduleAtFixedRate(Runnable task, long delay, long period, TimeUnit unit) {
            requestedDelay = Duration.of(delay, unit.toChronoUnit());
            requestedPeriod = Duration.of(period, unit.toChronoUnit());
            return super.scheduleAtFixedRate(task, 1, 1, TimeUnit.MILLISECONDS);
        }
    }

    @Nested
    @DisplayName("runOnce")
    @ExtendWith(OutputCaptureExtension.class)
    class RunOnce {

        @Test
        @DisplayName("should renew the claim again in the next minute and log only the video id and error type when one renewal fails")
        void renewsAfterFailure(CapturedOutput logs) {
            var mapper = mock(VideoMapper.class);
            var processor = mock(ReplayProcessor.class);
            var renewed = new CountDownLatch(1);
            when(mapper.next(any())).thenReturn(Optional.of(7L));
            when(mapper.acquire(any(), any(), any())).thenReturn(1);
            when(mapper.renew(any(), any(), any()))
                    .thenThrow(new TransientDataAccessResourceException("connection detail"))
                    .thenAnswer(call -> {
                        renewed.countDown();
                        return 1;
                    });
            var renewedWhileSaving = new boolean[1];
            doAnswer(call -> {
                renewedWhileSaving[0] = renewed.await(3, TimeUnit.SECONDS);
                return null;
            }).when(processor).process(any());
            var scheduler = new FastScheduler();
            var worker = new VideoWorker(mapper, processor, Clock.systemUTC(), mock(VideoCleanup.class),
                    mock(UploadProcessor.class));

            try (var executors = mockStatic(Executors.class, CALLS_REAL_METHODS)) {
                executors.when(Executors::newSingleThreadScheduledExecutor).thenReturn(scheduler);
                worker.runOnce();
            }

            assertThat(renewedWhileSaving[0]).isTrue();
            assertThat(scheduler.requestedDelay).isEqualTo(Duration.ofMinutes(1));
            assertThat(scheduler.requestedPeriod).isEqualTo(Duration.ofMinutes(1));
            assertThat(logs.getAll()).contains("id=7 cause=TransientDataAccessResourceException")
                    .doesNotContain("connection detail");
        }
    }
}
