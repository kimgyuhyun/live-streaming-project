package com.livestream.chat;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.timeout;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.lettuce.core.RedisException;
import jakarta.websocket.Session;
import java.net.SocketTimeoutException;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.data.redis.connection.Message;
import org.springframework.data.redis.listener.ChannelTopic;
import org.springframework.data.redis.listener.RedisMessageListenerContainer;
import org.springframework.data.redis.listener.Topic;
import org.springframework.http.HttpHeaders;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;
import org.springframework.web.socket.adapter.standard.StandardWebSocketSession;

class ChatWebSocketHandlerTest {

    @Nested
    @DisplayName("ChatWebSocketHandler.afterConnectionEstablished")
    class ConnectionEstablished {

        @Test
        @DisplayName("should set a five second write deadline for a native chat connection")
        void configuresNativeWriteDeadline() {
            var handler = new ChatWebSocketHandler(mock(ChatService.class),
                    mock(RedisMessageListenerContainer.class), new ObjectMapper());
            var nativeSession = mock(Session.class);
            Map<String, Object> properties = new HashMap<>();
            when(nativeSession.getUserProperties()).thenReturn(properties);
            var session = new StandardWebSocketSession(new HttpHeaders(), Map.of("channelId", 7L), null, null);
            session.initializeNativeSession(nativeSession);

            handler.afterConnectionEstablished(session);

            assertThat(properties).containsEntry("org.apache.tomcat.websocket.BLOCKING_SEND_TIMEOUT", 5000L);
        }
    }

    @Nested
    @DisplayName("ChatWebSocketHandler.afterConnectionClosed")
    class ConnectionClosed {

        @Test
        @DisplayName("should subscribe again for the next viewer when the last viewer left while Redis was disconnected")
        void subscribesAgainAfterFailedUnsubscribe() {
            var container = mock(RedisMessageListenerContainer.class);
            var handler = new ChatWebSocketHandler(mock(ChatService.class), container, new ObjectMapper());
            var last = chatSession("last", Map.of("channelId", 7L));
            handler.afterConnectionEstablished(last);
            doThrow(new RedisException("Currently not connected. Commands are rejected."))
                    .when(container).removeMessageListener(any(), any(Topic.class));

            handler.afterConnectionClosed(last, CloseStatus.NORMAL);
            handler.afterConnectionEstablished(chatSession("next", Map.of("channelId", 7L)));

            verify(container, times(2)).addMessageListener(handler, new ChannelTopic("chat:7"));
        }
    }

    @Nested
    @DisplayName("ChatWebSocketHandler.onMessage")
    class OnMessage {

        private final ChatWebSocketHandler handler = new ChatWebSocketHandler(mock(ChatService.class),
                mock(RedisMessageListenerContainer.class), new ObjectMapper());
        private final WebSocketSession slow = chatSession("slow", Map.of("channelId", 7L));
        private final WebSocketSession healthy = chatSession("healthy", Map.of("channelId", 7L));

        @Test
        @DisplayName("should keep healthy connections receiving while only the slow connection closes above 256 KiB queued")
        void isolatesQueueOverflow() throws Exception {
            var writing = new CountDownLatch(1);
            var release = new CountDownLatch(1);
            doAnswer(invocation -> {
                writing.countDown();
                if (!release.await(10, TimeUnit.SECONDS)) throw new AssertionError("write was not released");
                return null;
            }).when(slow).sendMessage(any());
            handler.afterConnectionEstablished(slow);
            handler.afterConnectionEstablished(healthy);

            try (var executor = Executors.newSingleThreadExecutor()) {
                try {
                    var firstDelivery = executor.submit(() -> handler.onMessage(roomMessage("첫 채팅"), null));
                    assertThat(writing.await(2, TimeUnit.SECONDS)).isTrue();
                    String belowLimit = "x".repeat(256 * 1024 - 1);
                    handler.onMessage(roomMessage(belowLimit), null);
                    verify(healthy, timeout(2000)).sendMessage(argThat(message -> message.getPayload().equals(belowLimit)));
                    verify(slow, never()).close(any());
                    handler.onMessage(roomMessage("y"), null);
                    verify(healthy, timeout(2000)).sendMessage(argThat(message -> message.getPayload().equals("y")));
                    verify(slow, never()).close(any());

                    handler.onMessage(roomMessage("z"), null);
                    verify(slow, timeout(2000)).close(any());
                    handler.onMessage(roomMessage("다음 채팅"), null);
                    verify(healthy, timeout(2000)).sendMessage(argThat(message -> message.getPayload().equals("다음 채팅")));
                    verify(healthy, never()).close(any());
                    release.countDown();
                    firstDelivery.get(2, TimeUnit.SECONDS);
                } finally {
                    release.countDown();
                }
            }
        }

        @Test
        @DisplayName("should keep healthy connections receiving when a single slow write times out")
        void isolatesSingleWriteTimeout() throws Exception {
            var writing = new CountDownLatch(1);
            var timeoutReached = new CountDownLatch(1);
            doAnswer(invocation -> {
                writing.countDown();
                if (!timeoutReached.await(10, TimeUnit.SECONDS)) throw new AssertionError("write was not released");
                throw new SocketTimeoutException("test write deadline reached");
            }).when(slow).sendMessage(any());
            handler.afterConnectionEstablished(slow);
            handler.afterConnectionEstablished(healthy);

            try (var executor = Executors.newSingleThreadExecutor()) {
                try {
                    var firstDelivery = executor.submit(() -> handler.onMessage(roomMessage("첫 채팅"), null));
                    assertThat(writing.await(2, TimeUnit.SECONDS)).isTrue();
                    verify(healthy, timeout(2000)).sendMessage(argThat(message -> message.getPayload().equals("첫 채팅")));
                    firstDelivery.get(2, TimeUnit.SECONDS);

                    timeoutReached.countDown();
                    verify(slow, timeout(2000)).close(any());
                    handler.onMessage(roomMessage("다음 채팅"), null);
                    verify(healthy, timeout(2000)).sendMessage(argThat(message -> message.getPayload().equals("다음 채팅")));
                    verify(healthy, never()).close(any());
                } finally {
                    timeoutReached.countDown();
                }
            }
        }
    }

    @Nested
    @DisplayName("ChatWebSocketHandler.handleTextMessage")
    class HandleTextMessage {

        @Test
        @DisplayName("should accept four thousand bytes and two hundred Korean characters but reject one extra byte without publishing")
        void limitsBodyBytes() throws Exception {
            var service = mock(ChatService.class);
            var handler = new ChatWebSocketHandler(service, mock(RedisMessageListenerContainer.class), new ObjectMapper());
            var sender = chatSession("sender", Map.of("channelId", 7L, "memberId", 12L, "sessionId", "session"));
            handler.afterConnectionEstablished(sender);
            String limit = ("😀" + "\u0301".repeat(8)).repeat(200);
            String korean = "한".repeat(200);
            String over = limit.substring(0, limit.length() - 1) + "\u20dd";
            when(service.send(anyLong(), anyLong(), anyString(), anyString(), anyBoolean())).thenReturn(ChatSendResult.SENT);
            for (String text : List.of(limit, korean, over)) {
                handler.handleTextMessage(sender, new TextMessage("{\"text\":\"" + text + "\"}"));
            }
            verify(service).send(7L, 12L, "session", limit, false);
            verify(service).send(7L, 12L, "session", korean, false);
            verifyNoMoreInteractions(service);
            verify(sender, timeout(2000)).sendMessage(argThat(message -> message.getPayload().toString().contains("INVALID_MESSAGE")
                    && message.getPayload().toString().contains("메시지가 너무 깁니다. 이모지를 줄여 주세요")));
        }

        @Test
        @DisplayName("should send INVALID_MESSAGE without publishing when the message has only full-width and no-break spaces")
        void rejectsUnicodeBlanks() throws Exception {
            var service = mock(ChatService.class);
            var handler = new ChatWebSocketHandler(service, mock(RedisMessageListenerContainer.class), new ObjectMapper());
            var sender = chatSession("sender", Map.of("channelId", 7L, "memberId", 12L, "sessionId", "session"));
            handler.afterConnectionEstablished(sender);

            handler.handleTextMessage(sender, new TextMessage("{\"text\":\"\u3000\u00A0\"}"));

            verifyNoInteractions(service);
            verify(sender).sendMessage(argThat(message -> message.getPayload().toString().contains("INVALID_MESSAGE")));
        }

        @Test
        @DisplayName("should send INVALID_MESSAGE without publishing when the message has only invisible characters")
        void rejectsInvisibleText() throws Exception {
            var service = mock(ChatService.class);
            var handler = new ChatWebSocketHandler(service, mock(RedisMessageListenerContainer.class), new ObjectMapper());
            var sender = chatSession("sender", Map.of("channelId", 7L, "memberId", 12L, "sessionId", "session"));
            handler.afterConnectionEstablished(sender);

            handler.handleTextMessage(sender, new TextMessage("{\"text\":\"\u200B\u3164\"}"));

            verifyNoInteractions(service);
            verify(sender).sendMessage(argThat(message -> message.getPayload().toString().contains("INVALID_MESSAGE")
                    && message.getPayload().toString().contains("메시지는 1~200자여야 합니다")));
        }

        @Test
        @DisplayName("should publish the message unchanged when invisible characters accompany visible ones")
        void keepsInvisibleCharactersInVisibleText() throws Exception {
            var service = mock(ChatService.class);
            when(service.send(anyLong(), anyLong(), anyString(), anyString(), anyBoolean())).thenReturn(ChatSendResult.SENT);
            var handler = new ChatWebSocketHandler(service, mock(RedisMessageListenerContainer.class), new ObjectMapper());
            var sender = chatSession("sender", Map.of("channelId", 7L, "memberId", 12L, "sessionId", "session"));
            handler.afterConnectionEstablished(sender);

            handler.handleTextMessage(sender, new TextMessage("{\"text\":\"👨\u200D👩\u200D👧\u200D👦\u200B\"}"));

            verify(service).send(7L, 12L, "session", "👨\u200D👩\u200D👧\u200D👦\u200B", false);
        }

        @Test
        @DisplayName("should process valid text messages at 4095 and 4096 UTF-8 bytes")
        void processesMessagesAtSizeBoundary() throws Exception {
            var service = mock(ChatService.class);
            var handler = new ChatWebSocketHandler(service, mock(RedisMessageListenerContainer.class), new ObjectMapper());
            var sender = mock(WebSocketSession.class);
            when(sender.getId()).thenReturn("sender");
            when(sender.getAttributes()).thenReturn(Map.of("channelId", 7L, "memberId", 12L, "sessionId", "session"));
            when(service.send(7L, 12L, "session", "안녕", false)).thenReturn(ChatSendResult.SENT);
            handler.afterConnectionEstablished(sender);

            var belowLimit = textMessageOfSize(4095);
            var atLimit = textMessageOfSize(4096);
            assertThat(belowLimit.getPayloadLength()).isEqualTo(4095);
            assertThat(atLimit.getPayloadLength()).isEqualTo(4096);

            handler.handleTextMessage(sender, belowLimit);
            verify(service).send(7L, 12L, "session", "안녕", false);
            handler.handleTextMessage(sender, atLimit);
            verify(service, times(2)).send(7L, 12L, "session", "안녕", false);
            verify(sender, never()).close(any());
        }

        @Test
        @DisplayName("should close only the sending connection with 1009 when its UTF-8 message exceeds 4096 bytes")
        void closesOnlyOversizedSender() throws Exception {
            var service = mock(ChatService.class);
            var handler = new ChatWebSocketHandler(service, mock(RedisMessageListenerContainer.class), new ObjectMapper());
            var sender = chatSession("sender", Map.of("channelId", 7L, "memberId", 12L, "sessionId", "session"));
            var observer = chatSession("observer", Map.of("channelId", 7L));
            handler.afterConnectionEstablished(sender);
            handler.afterConnectionEstablished(observer);
            var oversized = textMessageOfSize(4097);
            assertThat(oversized.getPayloadLength()).isEqualTo(4097);

            handler.handleTextMessage(sender, oversized);
            handler.onMessage(roomMessage("다음 채팅"), null);

            verify(sender).close(CloseStatus.TOO_BIG_TO_PROCESS);
            verifyNoInteractions(service);
            verify(observer, timeout(2000)).sendMessage(argThat(message -> message.getPayload().equals("다음 채팅")));
            verify(observer, never()).close(any());
        }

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
                    {"type":"ERROR","code":"RATE_LIMITED","message":"잠시 후 다시 보내 주세요","text":"안녕"}
                    """));
            verify(observer, never()).sendMessage(any());
        }

        @Test
        @DisplayName("should return the normalized text only when the message was rejected by the rate limit or slow mode")
        void returnsRejectedText() throws Exception {
            var mapper = new ObjectMapper();
            var service = mock(ChatService.class);
            var handler = new ChatWebSocketHandler(service, mock(RedisMessageListenerContainer.class), mapper);
            var returned = new HashMap<String, String>();
            for (ChatSendResult result : List.of(ChatSendResult.RATE_LIMITED, ChatSendResult.slowMode(3),
                    ChatSendResult.LOGIN_REQUIRED, ChatSendResult.BROADCAST_ENDED, ChatSendResult.FOLLOWERS_ONLY,
                    ChatSendResult.BANNED_WORD, ChatSendResult.CHECK_FAILED)) {
                when(service.send(anyLong(), anyLong(), anyString(), anyString(), anyBoolean())).thenReturn(result);
                var sender = chatSession(result.code().name(),
                        Map.of("channelId", 7L, "memberId", 12L, "sessionId", "session"));
                handler.afterConnectionEstablished(sender);

                handler.handleTextMessage(sender, new TextMessage("{\"text\":\" 안녕\\n하세요 \"}"));

                var sent = ArgumentCaptor.forClass(TextMessage.class);
                verify(sender).sendMessage(sent.capture());
                var error = mapper.readTree(sent.getValue().getPayload());
                assertThat(error.path("code").asText()).isEqualTo(result.code().name());
                if (error.has("text")) {
                    returned.put(result.code().name(), error.get("text").textValue());
                }
            }

            assertThat(returned).isEqualTo(Map.of("RATE_LIMITED", "안녕 하세요", "SLOW_MODE", "안녕 하세요"));
        }
    }

    @Nested
    @DisplayName("ChatWebSocketHandler.handleTextMessage connection limit")
    class ConnectionLimit {

        private static final long SECOND = 1_000_000_000L;

        private final ChatService service = mock(ChatService.class);
        // System.nanoTime은 음수일 수 있다
        private long now = -2 * SECOND;
        private final ChatWebSocketHandler handler = new ChatWebSocketHandler(service,
                mock(RedisMessageListenerContainer.class), new ObjectMapper()) {
            @Override
            long nanoTime() {
                return now;
            }
        };
        private final WebSocketSession sender = memberSession("sender");

        private WebSocketSession memberSession(String id) {
            when(service.send(anyLong(), anyLong(), anyString(), anyString(), anyBoolean()))
                    .thenReturn(ChatSendResult.BROADCAST_ENDED);
            var session = chatSession(id, Map.of("channelId", 7L, "memberId", 12L, "sessionId", "session"));
            handler.afterConnectionEstablished(session);
            return session;
        }

        private void type(WebSocketSession session, String text, int times) {
            for (int i = 0; i < times; i++) {
                handler.handleTextMessage(session, new TextMessage("{\"text\":\"" + text + "\"}"));
            }
        }

        private void verifyChecked(String text, int times) {
            verify(service, times(times)).send(7L, 12L, "session", text, false);
        }

        @Test
        @DisplayName("should check the twentieth message but answer the twenty-first with RATE_LIMITED and keep the connection open")
        void limitsChecksPerConnection() throws Exception {
            type(sender, "안녕", 20);
            verifyChecked("안녕", 20);

            type(sender, "스물한 번째", 1);

            verifyChecked("스물한 번째", 0);
            verify(sender).sendMessage(new TextMessage("{\"type\":\"ERROR\",\"code\":\"RATE_LIMITED\","
                    + "\"message\":\"잠시 후 다시 보내 주세요\",\"text\":\"스물한 번째\"}"));
            verify(sender, never()).close(any());
        }

        @Test
        @DisplayName("should check again once the oldest check is five seconds old even if blocked messages kept coming")
        void slidesWindow() {
            type(sender, "처음", 1);
            now += SECOND;
            type(sender, "안녕", 19);
            now += 4 * SECOND - 1;
            type(sender, "막힘", 30);
            verifyChecked("막힘", 0);

            now += 1;
            type(sender, "다시", 2);
            verifyChecked("다시", 1);

            now += SECOND;
            type(sender, "모두", 20);
            verifyChecked("모두", 19);
        }

        @Test
        @DisplayName("should not limit other connections or a new connection after the limited one closes")
        void countsEachConnectionSeparately() {
            var other = memberSession("other");
            type(sender, "안녕", 21);

            type(other, "다른 연결", 1);
            handler.afterConnectionClosed(sender, CloseStatus.NORMAL);
            type(memberSession("sender"), "새 연결", 1);

            verifyChecked("안녕", 20);
            verifyChecked("다른 연결", 1);
            verifyChecked("새 연결", 1);
        }

        @Test
        @DisplayName("should not count messages rejected for their format or length")
        void ignoresInvalidMessages() {
            type(sender, " ", 30);
            type(sender, "가".repeat(201), 30);

            type(sender, "안녕", 21);

            verifyChecked("안녕", 20);
        }
    }

    @Nested
    @DisplayName("ChatWebSocketHandler.afterConnectionEstablished recent")
    class Recent {
        @Test
        @DisplayName("should share two reads across two hundred connections when the first read is still running")
        void batchesConnections() throws Exception {
            var service = mock(ChatService.class);
            var container = mock(RedisMessageListenerContainer.class);
            var handler = new ChatWebSocketHandler(service, container, new ObjectMapper());
            var started = new CountDownLatch(1);
            var release = new CountDownLatch(1);
            var delivered = new CountDownLatch(200);
            var sessions = new java.util.ArrayList<WebSocketSession>();
            when(service.recent(7L)).thenAnswer(call -> {
                started.countDown();
                assertThat(release.await(5, TimeUnit.SECONDS)).isTrue();
                return java.util.Optional.of("first");
            }).thenReturn(java.util.Optional.of("second"));

            try {
                for (int i = 0; i < 200; i++) {
                    var socket = chatSession("viewer-" + i, Map.of("channelId", 7L, "recent", true));
                    sessions.add(socket);
                    doAnswer(call -> {
                        delivered.countDown();
                        return null;
                    }).when(socket).sendMessage(any());
                    handler.afterConnectionEstablished(socket);
                    if (i == 0) {
                        assertThat(started.await(2, TimeUnit.SECONDS)).isTrue();
                    }
                }
            } finally {
                release.countDown();
            }

            assertThat(delivered.await(5, TimeUnit.SECONDS)).isTrue();
            verify(service, times(2)).recent(7L);
            verify(container).addMessageListener(handler, new ChannelTopic("chat:7"));
            for (int i = 0; i < sessions.size(); i++) {
                String expected = i == 0 ? "first" : "second";
                verify(sessions.get(i)).sendMessage(argThat(frame -> frame.getPayload().equals(expected)));
            }
        }
    }

    private static WebSocketSession chatSession(String id, Map<String, Object> attributes) {
        var session = mock(WebSocketSession.class);
        when(session.getId()).thenReturn(id);
        when(session.getAttributes()).thenReturn(attributes);
        when(session.isOpen()).thenReturn(true);
        return session;
    }

    private static Message roomMessage(String text) {
        var message = mock(Message.class);
        when(message.getChannel()).thenReturn("chat:7".getBytes(StandardCharsets.UTF_8));
        when(message.getBody()).thenReturn(text.getBytes(StandardCharsets.UTF_8));
        return message;
    }

    private static TextMessage textMessageOfSize(int bytes) {
        String json = "{\"text\":\"안녕\"}";
        return new TextMessage(json + " ".repeat(bytes - json.getBytes(StandardCharsets.UTF_8).length));
    }
}
