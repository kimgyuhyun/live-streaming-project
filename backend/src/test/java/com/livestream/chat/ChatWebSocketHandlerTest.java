package com.livestream.chat;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.data.redis.listener.RedisMessageListenerContainer;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;

class ChatWebSocketHandlerTest {

    @Nested
    @DisplayName("ChatWebSocketHandler.handleTextMessage")
    class HandleTextMessage {

        @Test
        @DisplayName("should send RATE_LIMITED only to the sending connection and not deliver the sixth message within five seconds")
        void sendsRateLimitErrorOnlyToSender() throws Exception {
            long channelId = 7L;
            long memberId = 12L;
            var mapper = new ObjectMapper();
            var service = mock(ChatService.class);
            var handler = new ChatWebSocketHandler(service, mock(RedisMessageListenerContainer.class), mapper);
            var sender = mock(WebSocketSession.class);
            var observer = mock(WebSocketSession.class);
            when(sender.getId()).thenReturn("sender");
            when(sender.getAttributes()).thenReturn(Map.of(
                    "channelId", channelId, "memberId", memberId, "sessionId", "session"));
            when(observer.getId()).thenReturn("observer");
            when(observer.getAttributes()).thenReturn(Map.of("channelId", channelId));
            when(observer.isOpen()).thenReturn(true);
            handler.afterConnectionEstablished(sender);
            handler.afterConnectionEstablished(observer);
            when(service.send(channelId, memberId, "session", "안녕", false)).thenReturn(ChatSendResult.RATE_LIMITED);

            handler.handleTextMessage(sender, new TextMessage("""
                    {"text":"안녕"}
                    """));

            var sent = ArgumentCaptor.forClass(TextMessage.class);
            verify(sender).sendMessage(sent.capture());
            assertThat(mapper.readTree(sent.getValue().getPayload())).isEqualTo(mapper.readTree("""
                    {"type":"ERROR","code":"RATE_LIMITED","message":"잠시 후 다시 보내 주세요"}
                    """));
            verify(observer, never()).sendMessage(any());
        }
    }
}
