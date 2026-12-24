package com.livestream.notification;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Duration;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.redis.connection.Message;
import org.springframework.data.redis.connection.MessageListener;
import org.springframework.stereotype.Component;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

@Component
class NotificationStreams implements MessageListener {

    NotificationStreams(NotificationMapper mapper, ObjectMapper objectMapper,
                        @Value("${app.notification.stream-timeout:30m}") Duration timeout) {
    }

    SseEmitter open(long memberId) {
        throw new UnsupportedOperationException("not implemented");
    }

    void register(long memberId, SseEmitter emitter) {
        throw new UnsupportedOperationException("not implemented");
    }

    @Override
    public void onMessage(Message message, byte[] pattern) {
        throw new UnsupportedOperationException("not implemented");
    }

    void heartbeat() {
        throw new UnsupportedOperationException("not implemented");
    }

    public void stop() {
        throw new UnsupportedOperationException("not implemented");
    }
}
