package com.livestream.notification;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.stream.Collectors;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.connection.DefaultMessage;
import org.springframework.data.redis.connection.Message;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

class NotificationStreamsTest {

    private static final Duration SOON = Duration.ofSeconds(2);

    private final NotificationMapper mapper = mock(NotificationMapper.class);
    private final NotificationStreams streams =
            new NotificationStreams(mapper, new ObjectMapper(), Duration.ofMinutes(30));
    private final CountDownLatch release = new CountDownLatch(1);

    @AfterEach
    void unblock() {
        release.countDown();
    }

    private static Message notification(long broadcastId) {
        String body = "{\"broadcastId\":" + broadcastId + ",\"channelId\":7,\"channelName\":\"하늘\","
                + "\"title\":\"첫 방송\",\"startedAt\":\"2026-12-24T01:23:00Z\"}";
        return new DefaultMessage("notification:new".getBytes(StandardCharsets.UTF_8),
                body.getBytes(StandardCharsets.UTF_8));
    }

    // 보낸 내용을 모은다. SseEmitter처럼 보내기와 닫기가 같은 잠금을 쓴다
    private static class RecordingEmitter extends SseEmitter {
        final List<String> attempts = new CopyOnWriteArrayList<>();
        volatile boolean completed;

        @Override
        public synchronized void send(SseEventBuilder builder) throws IOException {
            attempts.add(builder.build().stream().map(part -> part.getData().toString()).collect(Collectors.joining()));
            write();
        }

        void write() throws IOException {
        }

        @Override
        public synchronized void complete() {
            completed = true;
        }
    }

    private final class BlockedEmitter extends RecordingEmitter {
        @Override
        void write() {
            try {
                release.await();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
    }

    @Nested
    class Deliver {

        @Test
        @DisplayName("should deliver to every open connection of the same member when a notification arrives")
        void everyConnection() {
            var first = new RecordingEmitter();
            var second = new RecordingEmitter();
            streams.register(1, first);
            streams.register(1, second);
            when(mapper.findRecipients(41)).thenReturn(List.of(1L, 2L));

            streams.onMessage(notification(41), null);

            await().atMost(SOON).untilAsserted(() -> assertThat(List.of(first, second)).allSatisfy(emitter ->
                    assertThat(emitter.attempts).singleElement().asString()
                            .contains("event:notification", "\"broadcastId\":41", "\"channelName\":\"하늘\"")));
        }

        @Test
        @DisplayName("should not read recipients from the database when no member is connected")
        void nobodyConnected() {
            streams.onMessage(notification(41), null);

            verify(mapper, never()).findRecipients(anyLong());
        }

        @Test
        @DisplayName("should deliver at once to a healthy connection when another connection is blocked")
        void blockedDoesNotDelayOthers() {
            var blocked = new BlockedEmitter();
            var healthy = new RecordingEmitter();
            streams.register(1, blocked);
            streams.register(2, healthy);
            when(mapper.findRecipients(anyLong())).thenReturn(List.of(1L, 2L));

            streams.onMessage(notification(41), null);
            streams.onMessage(notification(42), null);

            await().atMost(SOON).untilAsserted(() -> assertThat(healthy.attempts).hasSize(2));
            assertThat(blocked.attempts).hasSize(1);
        }
    }

    @Nested
    class Heartbeat {

        @Test
        @DisplayName("should drop a blocked connection by the second signal and send nothing more to it when it never finishes sending")
        void dropsBlocked() {
            var blocked = new BlockedEmitter();
            var healthy = new RecordingEmitter();
            streams.register(1, blocked);
            streams.register(2, healthy);
            when(mapper.findRecipients(anyLong())).thenReturn(List.of(1L, 2L));

            streams.heartbeat();
            await().atMost(SOON).until(() -> blocked.attempts.size() == 1 && healthy.attempts.size() == 1);
            streams.onMessage(notification(41), null);
            await().atMost(SOON).until(() -> healthy.attempts.size() == 2);
            streams.heartbeat();
            await().atMost(SOON).until(() -> healthy.attempts.size() == 3);
            release.countDown();

            // 막힌 전송이 풀려도 쌓인 알림을 보내지 않고 닫는다
            await().atMost(SOON).until(() -> blocked.completed);
            assertThat(blocked.attempts).hasSize(1);
            assertThat(healthy.completed).isFalse();
        }

        @Test
        @DisplayName("should keep the connection and deliver both notifications when one signal fires while the first is still being sent and the second is waiting, and the first then finishes")
        void keepsBusy() {
            var busy = new BlockedEmitter();
            streams.register(1, busy);
            when(mapper.findRecipients(anyLong())).thenReturn(List.of(1L));

            streams.onMessage(notification(41), null);
            await().atMost(SOON).until(() -> busy.attempts.size() == 1);
            streams.onMessage(notification(42), null);
            streams.heartbeat();
            release.countDown();

            await().atMost(SOON).untilAsserted(() -> {
                assertThat(busy.attempts).anySatisfy(sent -> assertThat(sent).contains("\"broadcastId\":41"));
                assertThat(busy.attempts).anySatisfy(sent -> assertThat(sent).contains("\"broadcastId\":42"));
            });
            // 목록에 남아 있어 다음 알림도 받는다
            streams.onMessage(notification(43), null);
            await().atMost(SOON).untilAsserted(() -> assertThat(busy.attempts)
                    .anySatisfy(sent -> assertThat(sent).contains("\"broadcastId\":43")));
            assertThat(busy.completed).isFalse();
        }

        @Test
        @DisplayName("should drop a connection when sending to it fails")
        void dropsFailed() {
            var broken = new RecordingEmitter() {
                @Override
                void write() throws IOException {
                    throw new IOException("broken pipe");
                }
            };
            streams.register(1, broken);
            streams.heartbeat();
            await().atMost(SOON).until(() -> broken.attempts.size() == 1);

            // 목록이 비면 받을 회원을 읽지 않는다
            await().atMost(SOON).untilAsserted(() -> {
                clearInvocations(mapper);
                streams.onMessage(notification(41), null);
                verify(mapper, never()).findRecipients(anyLong());
            });
            assertThat(broken.attempts).hasSize(1);
        }
    }

    @Nested
    class Stop {

        @Test
        @DisplayName("should close a connection immediately when it opens while the server is stopping")
        void closesLateConnection() {
            var early = new RecordingEmitter();
            streams.register(1, early);
            streams.stop();
            assertThat(early.completed).isTrue();

            var late = new RecordingEmitter();
            streams.register(2, late);

            assertThat(late.completed).isTrue();
        }
    }
}
