package com.livestream.notification;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

@Component
class NotificationPublisher {
    private static final Logger log = LoggerFactory.getLogger(NotificationPublisher.class);
    static final String CHANNEL = "notification:new";
    private final NotificationMapper mapper;
    private final StringRedisTemplate redis;
    private final ObjectMapper objectMapper;

    NotificationPublisher(NotificationMapper mapper, StringRedisTemplate redis, ObjectMapper objectMapper) {
        this.mapper = mapper;
        this.redis = redis;
        this.objectMapper = objectMapper;
    }

    // 알림을 커밋한 뒤에 부른다
    void publish(long broadcastId) {
        try {
            redis.convertAndSend(CHANNEL, objectMapper.writeValueAsString(mapper.findNew(broadcastId)));
        } catch (JsonProcessingException | RuntimeException failure) {
            // 알림은 이미 알림함에 있어 화면을 다시 볼 때 보인다. 다시 보내지 않는다(PRD viewer V8)
            log.error("방송 시작 알림 발행 실패 broadcastId={}", broadcastId, failure);
        }
    }
}
