package com.livestream.channel;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.willThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.scheduling.TaskScheduler;
import org.yaml.snakeyaml.Yaml;

// 12초를 기다리지 않는다. 예약된 시각과 작업을 잡아 직접 실행한다
@ExtendWith(OutputCaptureExtension.class)
class PublisherRecheckSchedulerTest {

    private static final long CHANNEL_ID = 5L;
    private static final Set<String> IDLE_IDS = Set.of("idle-1", "idle-2");
    private static final Instant NOW = Instant.parse("2027-01-02T00:00:00Z");

    private PublisherDisconnector publisherDisconnector;
    private TaskScheduler taskScheduler;
    private PublisherRecheckScheduler scheduler;

    @BeforeEach
    void setUp() {
        publisherDisconnector = mock(PublisherDisconnector.class);
        taskScheduler = mock(TaskScheduler.class);
        given(taskScheduler.getClock()).willReturn(Clock.fixed(NOW, ZoneOffset.UTC));
        scheduler = new PublisherRecheckScheduler(publisherDisconnector, taskScheduler);
    }

    private Runnable scheduledTask() {
        ArgumentCaptor<Runnable> task = ArgumentCaptor.forClass(Runnable.class);
        verify(taskScheduler).schedule(task.capture(), any(Instant.class));
        return task.getValue();
    }

    @Nested
    @DisplayName("PublisherRecheckScheduler.schedule")
    class Schedule {

        @Test
        @DisplayName("should book the recheck 12 seconds later without disconnecting anything now")
        void booksRecheckTwelveSecondsLater() {
            scheduler.schedule(CHANNEL_ID, IDLE_IDS);

            verify(taskScheduler).schedule(any(Runnable.class), eq(NOW.plusSeconds(12)));
            verify(publisherDisconnector, never()).disconnect(anyLong(), any());
        }

        @Test
        @DisplayName("should disconnect the channel's publishers among the given connections when the recheck runs")
        void disconnectsGivenConnections() {
            scheduler.schedule(CHANNEL_ID, IDLE_IDS);

            scheduledTask().run();

            verify(publisherDisconnector).disconnect(CHANNEL_ID, IDLE_IDS);
        }

        @Test
        @DisplayName("should log only the channel id and the exception type when the recheck fails")
        void logsFailureWithoutMessage(CapturedOutput output) {
            willThrow(new IllegalStateException("query key=secret")).given(publisherDisconnector)
                    .disconnect(CHANNEL_ID, IDLE_IDS);
            scheduler.schedule(CHANNEL_ID, IDLE_IDS);

            scheduledTask().run();

            assertThat(output).contains("WARN", "channelId=5 cause=IllegalStateException").doesNotContain("secret");
        }
    }

    @Nested
    @DisplayName("PublisherRecheckScheduler.DELAY")
    class Delay {

        // gradle은 backend/에서 테스트를 돌린다
        private static final Path MEDIAMTX_YML = Path.of("..", "infra", "mediamtx", "mediamtx.yml");

        @Test
        @DisplayName("should be longer than the read timeout in mediamtx.yml")
        void isLongerThanMediaMtxReadTimeout() throws Exception {
            Map<String, Object> conf;
            try (Reader reader = Files.newBufferedReader(MEDIAMTX_YML, StandardCharsets.UTF_8)) {
                conf = new Yaml().load(reader);
            }
            // "10s" → PT10s
            Duration readTimeout = Duration.parse("PT" + conf.get("readTimeout"));

            assertThat(readTimeout).isLessThan(PublisherRecheckScheduler.DELAY);
        }
    }

    @Nested
    @DisplayName("PublisherRecheckScheduler.warnUnfinished")
    class WarnUnfinished {

        // 실제 스케줄러에 12초짜리 예약을 남기고 컨텍스트를 닫는다
        @Test
        @DisplayName("should warn with the channel id and not wait for the recheck when the server stops before it runs")
        void warnsOnShutdown(CapturedOutput output) {
            long startedAt;
            try (var context = new AnnotationConfigApplicationContext()) {
                context.registerBean(PublisherDisconnector.class, () -> publisherDisconnector);
                context.register(PublisherRecheckScheduler.class);
                context.refresh();
                context.getBean(PublisherRecheckScheduler.class).schedule(CHANNEL_ID, IDLE_IDS);
                startedAt = System.nanoTime();
            }

            assertThat(Duration.ofNanos(System.nanoTime() - startedAt)).isLessThan(Duration.ofSeconds(6));
            assertThat(output).contains("WARN", "channelIds=[5]");
            verify(publisherDisconnector, never()).disconnect(anyLong(), any());
        }

        @Test
        @DisplayName("should not warn when every recheck has run, including a failed one")
        void staysQuietWhenNothingIsLeft(CapturedOutput output) {
            willThrow(new IllegalStateException("down")).given(publisherDisconnector).disconnect(CHANNEL_ID, IDLE_IDS);
            scheduler.schedule(CHANNEL_ID, IDLE_IDS);
            scheduledTask().run();

            scheduler.warnUnfinished();

            assertThat(output).doesNotContain("channelIds=");
        }
    }
}
