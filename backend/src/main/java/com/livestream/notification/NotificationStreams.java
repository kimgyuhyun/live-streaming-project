package com.livestream.notification;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayDeque;
import java.util.List;
import java.util.Map;
import java.util.Queue;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.SmartLifecycle;
import org.springframework.data.redis.connection.Message;
import org.springframework.data.redis.connection.MessageListener;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter.SseEventBuilder;

// 이 서버에 열려 있는 알림 연결. 새 알림이 오면 그 알림을 받은 회원의 연결에만 보낸다(PRD viewer V8)
@Component
class NotificationStreams implements MessageListener, SmartLifecycle {
    private static final Logger log = LoggerFactory.getLogger(NotificationStreams.class);
    private static final int STOP_LIMIT_SECONDS = 5;
    // 끊긴 브라우저가 스스로 다시 붙기 전에 기다리는 시간. 크롬의 기본값과 같다
    private static final int RECONNECT_MILLIS = 3_000;

    private final NotificationMapper mapper;
    private final ObjectMapper objectMapper;
    private final Duration timeout;
    private final Map<Long, Set<Connection>> connectionsByMember = new ConcurrentHashMap<>();
    private volatile boolean running;
    private volatile boolean stopping;

    // 시간이 되면 닫고 화면이 다시 붙을 때 로그인을 다시 확인한다
    NotificationStreams(NotificationMapper mapper, ObjectMapper objectMapper,
                        @Value("${app.notification.stream-timeout:30m}") Duration timeout) {
        this.mapper = mapper;
        this.objectMapper = objectMapper;
        this.timeout = timeout;
    }

    SseEmitter open(long memberId) {
        var emitter = new SseEmitter(timeout.toMillis());
        // 스스로 끝맺지 않으면 Spring이 시간 초과를 오류로 처리하고 경고를 남긴다
        emitter.onTimeout(emitter::complete);
        try {
            // Spring은 첫 이벤트를 보낼 때 응답 헤더를 보낸다. 바로 보내지 않으면 화면이 연결된 것을 다음 신호까지 모른다
            emitter.send(SseEmitter.event().reconnectTime(RECONNECT_MILLIS));
        } catch (IOException impossible) {
            // 응답에 연결되기 전이라 쌓아 두기만 한다
            throw new UncheckedIOException(impossible);
        }
        register(memberId, emitter);
        return emitter;
    }

    void register(long memberId, SseEmitter emitter) {
        var connection = new Connection(memberId, emitter);
        emitter.onCompletion(() -> remove(connection));
        connectionsByMember.compute(memberId, (id, connections) -> {
            Set<Connection> opened = connections == null ? ConcurrentHashMap.newKeySet() : connections;
            opened.add(connection);
            return opened;
        });
        // 넣은 뒤에 본다. 먼저 보면 그사이 시작한 종료가 이 연결을 놓친다
        if (stopping) {
            remove(connection);
            emitter.complete();
        }
    }

    @Override
    public void onMessage(Message message, byte[] pattern) {
        if (connectionsByMember.isEmpty()) {
            return;
        }
        try {
            long broadcastId = objectMapper.readTree(message.getBody()).required("broadcastId").longValue();
            String notification = new String(message.getBody(), StandardCharsets.UTF_8);
            for (long memberId : mapper.findRecipients(broadcastId)) {
                for (Connection connection : connectionsByMember.getOrDefault(memberId, Set.of())) {
                    connection.send(SseEmitter.event().name("notification").data(notification));
                }
            }
        } catch (IOException | RuntimeException failure) {
            // 알림은 이미 알림함에 있다. 다시 보내지 않는다
            log.error("방송 시작 알림 전달 실패", failure);
        }
    }

    // nginx가 60초 동안 조용한 연결을 끊는 것을 막고, 떠났거나 막힌 연결을 찾아 뺀다
    @Scheduled(fixedRate = 25, timeUnit = TimeUnit.SECONDS)
    void heartbeat() {
        for (Connection connection : connections()) {
            if (connection.isStuck()) {
                remove(connection);
                connection.close(() -> { });
            } else {
                connection.send(SseEmitter.event().comment(""));
            }
        }
    }

    private List<Connection> connections() {
        return connectionsByMember.values().stream().flatMap(Set::stream).toList();
    }

    private void remove(Connection connection) {
        connectionsByMember.computeIfPresent(connection.memberId, (id, connections) -> {
            connections.remove(connection);
            return connections.isEmpty() ? null : connections;
        });
    }

    @Override
    public void start() {
        running = true;
    }

    @Override
    public boolean isRunning() {
        return running;
    }

    // 웹 서버보다 먼저 멈춘다(SmartLifecycle의 기본 순서). 열린 연결이 남으면 웹 서버가 진행 중인 요청으로 보고 기다린다
    @Override
    public void stop() {
        stopping = true;
        List<Connection> open = connections();
        var closed = new CountDownLatch(open.size());
        for (Connection connection : open) {
            connection.close(closed::countDown);
        }
        try {
            if (!closed.await(STOP_LIMIT_SECONDS, TimeUnit.SECONDS)) {
                log.warn("닫지 못한 알림 연결 {}개를 두고 종료한다", closed.getCount());
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        running = false;
    }

    private final class Connection {
        private final long memberId;
        private final SseEmitter emitter;
        private final Queue<SseEventBuilder> pending = new ArrayDeque<>();
        private boolean sending;
        private boolean closed;
        private long finished;
        private long finishedAtLastSignal = -1;

        Connection(long memberId, SseEmitter emitter) {
            this.memberId = memberId;
            this.emitter = emitter;
        }

        // 앞 신호 뒤로 끝난 전송이 없는데 아직 보내는 중이면 막힌 것이다. 보내는 중이라는 것만으로는 막혔는지 모른다
        synchronized boolean isStuck() {
            boolean stuck = sending && finished == finishedAtLastSignal;
            finishedAtLastSignal = finished;
            return stuck;
        }

        // 한 연결의 느린 전송이 다른 연결을 기다리게 하지 않는다
        synchronized void send(SseEventBuilder event) {
            if (closed) {
                return;
            }
            pending.add(event);
            if (!sending) {
                sending = true;
                Thread.startVirtualThread(this::drain);
            }
        }

        private void drain() {
            SseEventBuilder event;
            while ((event = next()) != null) {
                try {
                    emitter.send(event);
                    finishOne();
                } catch (IOException | IllegalStateException gone) {
                    // 상대가 떠났거나 쓰기 제한 시간을 넘겼다. 응답은 서블릿 컨테이너가 끝낸다
                    remove(this);
                    discard();
                    return;
                }
            }
        }

        private synchronized SseEventBuilder next() {
            SseEventBuilder event = pending.poll();
            sending = event != null;
            return event;
        }

        private synchronized void finishOne() {
            finished++;
        }

        private synchronized void discard() {
            closed = true;
            pending.clear();
        }

        // 막힌 전송이 있으면 SseEmitter의 잠금 때문에 그 전송이 끝날 때까지 기다린다. 부른 쪽은 기다리지 않는다
        void close(Runnable afterClose) {
            discard();
            Thread.startVirtualThread(() -> {
                emitter.complete();
                afterClose.run();
            });
        }
    }
}
