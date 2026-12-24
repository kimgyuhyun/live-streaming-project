package com.livestream.notification;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.redis.connection.RedisConnectionFactory;
import org.springframework.data.redis.listener.ChannelTopic;
import org.springframework.data.redis.listener.RedisMessageListenerContainer;

@Configuration(proxyBeanMethods = false)
class NotificationRedisConfig {

    // 받을 회원 조회가 채팅 전달을 늦추지 않게 채팅과 따로 받는다(PRD viewer V8).
    // 서버가 뜰 때 한 번 구독하고 연결이 드나들어도 바꾸지 않는다. Redis가 끊긴 동안 구독을 바꾸면 실패해 어긋날 수 있다
    @Bean
    RedisMessageListenerContainer notificationRedisMessageListenerContainer(RedisConnectionFactory connectionFactory,
                                                                            NotificationStreams streams) {
        var container = new RedisMessageListenerContainer();
        container.setConnectionFactory(connectionFactory);
        container.addMessageListener(streams, new ChannelTopic(NotificationPublisher.CHANNEL));
        return container;
    }
}
