package com.livestream.notification;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

@Component
class NotificationPublisher {

    NotificationPublisher(NotificationMapper mapper, StringRedisTemplate redis, ObjectMapper objectMapper) {
    }

    void publish(long broadcastId) {
        throw new UnsupportedOperationException("not implemented");
    }
}
