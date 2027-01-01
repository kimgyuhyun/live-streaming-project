package com.livestream.chat;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.livestream.common.text.MessageText;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Queue;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import java.util.concurrent.TimeUnit;
import org.apache.tomcat.websocket.Constants;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.data.redis.connection.Message;
import org.springframework.data.redis.connection.MessageListener;
import org.springframework.data.redis.listener.ChannelTopic;
import org.springframework.data.redis.listener.RedisMessageListenerContainer;
import org.springframework.stereotype.Component;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;
import org.springframework.web.socket.adapter.standard.StandardWebSocketSession;
import org.springframework.web.socket.handler.ConcurrentWebSocketSessionDecorator;
import org.springframework.web.socket.handler.SessionLimitExceededException;
import org.springframework.web.socket.handler.TextWebSocketHandler;

@Component
class ChatWebSocketHandler extends TextWebSocketHandler implements MessageListener {

    private static final Logger log = LoggerFactory.getLogger(ChatWebSocketHandler.class);
    private static final int SEND_TIME_LIMIT_MS = 5_000;
    private static final int BUFFER_SIZE_LIMIT_BYTES = 256 * 1024;
    private static final int RECEIVE_SIZE_LIMIT_BYTES = 4 * 1024;
    // 거절되는 글도 Redis를 부르므로 연결마다 보내기 확인의 횟수를 막는다. 회원의 도배 제한(5초 5개)은 ChatService가 따로 본다
    private static final int MAX_CHECKS = 20;
    private static final long CHECK_WINDOW_NANOS = TimeUnit.SECONDS.toNanos(5);
    private static final String CHAT_CHANNEL_PREFIX = "chat:";

    private final ChatService chatService;
    private final RedisMessageListenerContainer listenerContainer;
    private final ObjectMapper objectMapper;
    private final ConcurrentMap<Long, ConcurrentMap<String, ChatConnection>> rooms =
            new ConcurrentHashMap<>();

    private final ConcurrentMap<Long, List<ChatConnection>> waitingForRecent = new ConcurrentHashMap<>();

    ChatWebSocketHandler(ChatService chatService,
                         @Qualifier("chatRedisMessageListenerContainer") RedisMessageListenerContainer chatRedisMessageListenerContainer,
                         ObjectMapper objectMapper) {
        this.chatService = chatService;
        this.listenerContainer = chatRedisMessageListenerContainer;
        this.objectMapper = objectMapper;
    }

    @Override
    public void afterConnectionEstablished(WebSocketSession session) {
        session.setTextMessageSizeLimit(RECEIVE_SIZE_LIMIT_BYTES);
        if (session instanceof StandardWebSocketSession standardSession) {
            // The emitting thread may be the only writer, so the transport needs its own deadline.
            standardSession.getNativeSession().getUserProperties()
                    .put(Constants.BLOCKING_SEND_TIMEOUT_PROPERTY, (long) SEND_TIME_LIMIT_MS);
        }
        long channelId = channelIdOf(session);
        var connection = new ChatConnection(session);
        rooms.compute(channelId, (id, connections) -> {
            if (connections == null) {
                connections = new ConcurrentHashMap<>();
                listenerContainer.addMessageListener(this, new ChannelTopic(CHAT_CHANNEL_PREFIX + id));
            }
            connections.put(session.getId(), connection);
            return connections;
        });
        if (Boolean.TRUE.equals(session.getAttributes().get("recent"))) {
            requestRecent(channelId, connection);
        }
    }

    private void requestRecent(long channelId, ChatConnection connection) {
        waitingForRecent.compute(channelId, (id, waiting) -> {
            if (waiting == null) {
                Thread.startVirtualThread(() -> sendRecent(channelId, connection));
                return new ArrayList<>();
            }
            // 이미 읽기 시작한 결과에는 이 연결의 구독 전에 온 글이 빠질 수 있다.
            waiting.add(connection);
            return waiting;
        });
    }

    private void sendRecent(long channelId, ChatConnection first) {
        List<ChatConnection> batch = List.of(first);
        while (!batch.isEmpty()) {
            var recent = chatService.recent(channelId);
            if (recent.isPresent()) {
                var frame = new TextMessage(recent.get());
                for (ChatConnection connection : batch) {
                    connection.send(frame, true);
                }
            }
            var next = new ArrayList<ChatConnection>();
            waitingForRecent.compute(channelId, (id, waiting) -> {
                next.addAll(waiting);
                return next.isEmpty() ? null : new ArrayList<>();
            });
            batch = next;
        }
    }

    @Override
    protected void handleTextMessage(WebSocketSession session, TextMessage message) {
        if (message.getPayloadLength() > RECEIVE_SIZE_LIMIT_BYTES) {
            ChatConnection connection = connectionOf(session);
            if (connection == null || connection.discardPending()) {
                closeSession(session, CloseStatus.TOO_BIG_TO_PROCESS);
            }
            return;
        }
        Long memberId = memberIdOf(session);
        if (memberId == null) {
            sendError(session, "LOGIN_REQUIRED", "로그인이 필요합니다");
            return;
        }

        String sessionId = (String) session.getAttributes().get("sessionId");
        if (sessionId == null) {
            sendError(session, "LOGIN_REQUIRED", "로그인이 필요합니다");
            return;
        }

        try {
            JsonNode body = objectMapper.readTree(message.getPayload());
            if (body == null || !body.isObject() || !body.has("text") || !body.get("text").isTextual()) {
                sendError(session, "INVALID_MESSAGE", "메시지는 1~200자여야 합니다");
                return;
            }
            String text = MessageText.normalize(body.get("text").textValue());
            if (!MessageText.hasVisibleText(text) || MessageText.visibleLength(text) > 200) {
                sendError(session, "INVALID_MESSAGE", "메시지는 1~200자여야 합니다");
                return;
            }
            if (text.getBytes(StandardCharsets.UTF_8).length > 4000) {
                sendError(session, "INVALID_MESSAGE", "메시지가 너무 깁니다. 이모지를 줄여 주세요");
                return;
            }
            long channelId = channelIdOf(session);
            boolean streamer = memberId.equals(session.getAttributes().get("channelOwnerId"));
            ChatConnection connection = connectionOf(session);
            ChatSendResult result = connection != null && !connection.startCheck(nanoTime())
                    ? ChatSendResult.RATE_LIMITED
                    : chatService.send(channelId, memberId, sessionId, text, streamer);
            if (result.code() != ChatSendResult.Code.SENT) {
                sendError(session, new ChatError("ERROR", result.code().name(), result.message(),
                        result.code().returnsText() ? text : null));
            }
        } catch (JsonProcessingException e) {
            sendError(session, "INVALID_MESSAGE", "메시지는 1~200자여야 합니다");
        }
    }

    @Override
    public void afterConnectionClosed(WebSocketSession session, CloseStatus status) {
        long channelId = channelIdOf(session);
        rooms.computeIfPresent(channelId, (id, connections) -> {
            ChatConnection connection = connections.remove(session.getId());
            if (connection != null) {
                connection.discardPending();
            }
            if (connections.isEmpty()) {
                try {
                    listenerContainer.removeMessageListener(this, new ChannelTopic(CHAT_CHANNEL_PREFIX + id));
                } catch (RuntimeException failure) {
                    // Redis가 끊겨 구독을 끊지 못해도 방은 지운다. 빈 방이 남으면 다음 입장이 다시 구독하지 않아 채팅을 받지 못한다
                    log.warn("could not unsubscribe chat channel {} ({})", id, failure.getClass().getSimpleName());
                }
                return null;
            }
            return connections;
        });
    }

    @Override
    public void onMessage(Message message, byte[] pattern) {
        String channel = new String(message.getChannel(), StandardCharsets.UTF_8);
        long channelId = Long.parseLong(channel.substring(CHAT_CHANNEL_PREFIX.length()));
        Map<String, ChatConnection> connections = rooms.get(channelId);
        if (connections == null) {
            return;
        }

        TextMessage chatMessage = new TextMessage(message.getBody());
        for (ChatConnection connection : connections.values()) {
            if (connection.socket.isOpen()) {
                connection.send(chatMessage, true);
            }
        }
    }

    private void sendError(WebSocketSession session, String code, String message) {
        sendError(session, new ChatError("ERROR", code, message, null));
    }

    private void sendError(WebSocketSession session, ChatError body) {
        try {
            var error = new TextMessage(objectMapper.writeValueAsString(body));
            ChatConnection connection = connectionOf(session);
            if (connection == null) {
                session.sendMessage(error);
            } else {
                connection.send(error, false);
            }
        } catch (IOException e) {
            closeSession(session, CloseStatus.SERVER_ERROR);
        }
    }

    private ChatConnection connectionOf(WebSocketSession session) {
        var connections = rooms.get(channelIdOf(session));
        return connections == null ? null : connections.get(session.getId());
    }

    private static void closeSession(WebSocketSession session, CloseStatus status) {
        try {
            session.close(status);
        } catch (IOException ignored) {
            // The socket is already unusable.
        }
    }

    // 테스트가 시각을 정한다
    long nanoTime() {
        return System.nanoTime();
    }

    private static Long memberIdOf(WebSocketSession session) {
        Object memberId = session.getAttributes().get("memberId");
        return memberId instanceof Number number ? number.longValue() : null;
    }

    private static long channelIdOf(WebSocketSession session) {
        Object channelId = session.getAttributes().get("channelId");
        if (channelId instanceof Number number) {
            return number.longValue();
        }
        throw new IllegalStateException("Missing channelId in WebSocket session");
    }

    // text는 보낸 사람의 입력칸에 되돌릴 글. 돌려주지 않는 거절에는 칸이 없다
    private record ChatError(String type, String code, String message,
                             @JsonInclude(JsonInclude.Include.NON_NULL) String text) {
    }

    private static final class ChatConnection {
        private final ConcurrentWebSocketSessionDecorator socket;
        private final Queue<TextMessage> pending = new ArrayDeque<>();
        private final Queue<Long> checkedAtNanos = new ArrayDeque<>();
        private int pendingBytes;
        private boolean draining;
        private boolean closed;

        ChatConnection(WebSocketSession session) {
            socket = new ConcurrentWebSocketSessionDecorator(session, SEND_TIME_LIMIT_MS, BUFFER_SIZE_LIMIT_BYTES);
        }

        // 직전 5초에 시작한 확인이 20개면 false. false인 글은 세지 않는다
        synchronized boolean startCheck(long nowNanos) {
            while (!checkedAtNanos.isEmpty() && nowNanos - checkedAtNanos.element() >= CHECK_WINDOW_NANOS) {
                checkedAtNanos.remove();
            }
            if (checkedAtNanos.size() >= MAX_CHECKS) {
                return false;
            }
            return checkedAtNanos.add(nowNanos);
        }

        void send(TextMessage message, boolean asynchronous) {
            int bytes = message.getPayloadLength();
            synchronized (this) {
                if (closed) {
                    return;
                }
                if (bytes > BUFFER_SIZE_LIMIT_BYTES - pendingBytes) {
                    discardPending();
                    Thread.startVirtualThread(() -> closeSession(socket, CloseStatus.SESSION_NOT_RELIABLE));
                    return;
                }
                pending.add(message);
                pendingBytes += bytes;
                if (draining) {
                    return;
                }
                draining = true;
            }

            if (asynchronous) {
                // Never make the room's delivery wait for a network write to one connection.
                Thread.startVirtualThread(this::drain);
            } else {
                drain();
            }
        }

        private void drain() {
            TextMessage message;
            while ((message = nextMessage()) != null) {
                try {
                    socket.sendMessage(message);
                } catch (SessionLimitExceededException e) {
                    close(e.getStatus());
                    return;
                } catch (IOException | IllegalStateException e) {
                    close(CloseStatus.SERVER_ERROR);
                    return;
                }
            }
        }

        private synchronized TextMessage nextMessage() {
            TextMessage message = pending.poll();
            if (message == null) {
                draining = false;
            } else {
                pendingBytes -= message.getPayloadLength();
            }
            return message;
        }

        private void close(CloseStatus status) {
            if (discardPending()) {
                closeSession(socket, status);
            }
        }

        synchronized boolean discardPending() {
            if (closed) {
                return false;
            }
            closed = true;
            pending.clear();
            pendingBytes = 0;
            return true;
        }
    }
}
