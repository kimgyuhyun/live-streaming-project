package com.livestream.chat;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.redis.connection.RedisConnectionFactory;
import org.springframework.data.redis.listener.ChannelTopic;
import org.springframework.data.redis.listener.RedisMessageListenerContainer;

@Configuration(proxyBeanMethods = false)
class ChatRedisConfig {

    // 채팅방 채널은 chat:{채널ID}라 겹치지 않는다
    private static final String KEEP_LISTENING_CHANNEL = "chat:keep-listening";

    // 컨테이너는 구독이 하나도 없으면 연결을 닫고 첫 구독 때 다시 연다. 그사이 겹친 다른 방의 구독은 오류 없이 빠진다.
    // 아무도 발행하지 않는 채널을 늘 구독해 그 전환을 없앤다(PRD chat C2).
    // 시작 단계에서는 웹 서버가 먼저 요청을 받을 수 있어, 빈을 만들 때(initMethod) 구독까지 끝낸다
    @Bean(initMethod = "start")
    RedisMessageListenerContainer chatRedisMessageListenerContainer(RedisConnectionFactory connectionFactory) {
        RedisMessageListenerContainer container = new RedisMessageListenerContainer();
        container.setConnectionFactory(connectionFactory);
        container.addMessageListener((message, pattern) -> { }, new ChannelTopic(KEEP_LISTENING_CHANNEL));
        return container;
    }
}
