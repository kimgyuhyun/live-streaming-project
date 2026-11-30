package com.livestream.chat;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.text.BreakIterator;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.data.redis.connection.Message;
import org.springframework.data.redis.connection.MessageListener;
import org.springframework.data.redis.listener.ChannelTopic;
import org.springframework.data.redis.listener.RedisMessageListenerContainer;
import org.springframework.stereotype.Component;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;
import org.springframework.web.socket.handler.ConcurrentWebSocketSessionDecorator;
import org.springframework.web.socket.handler.TextWebSocketHandler;

@Component
class ChatWebSocketHandler extends TextWebSocketHandler implements MessageListener {

    private static final int SEND_TIME_LIMIT_MS = 5_000;
    private static final int BUFFER_SIZE_LIMIT_BYTES = 256 * 1024;
    private static final String CHAT_CHANNEL_PREFIX = "chat:";

    private final ChatService chatService;
    private final RedisMessageListenerContainer listenerContainer;
    private final ObjectMapper objectMapper;
    private final ConcurrentMap<Long, ConcurrentMap<String, ConcurrentWebSocketSessionDecorator>> rooms =
            new ConcurrentHashMap<>();

    ChatWebSocketHandler(ChatService chatService,
                         @Qualifier("chatRedisMessageListenerContainer") RedisMessageListenerContainer chatRedisMessageListenerContainer,
                         ObjectMapper objectMapper) {
        this.chatService = chatService;
        this.listenerContainer = chatRedisMessageListenerContainer;
        this.objectMapper = objectMapper;
    }

    @Override
    public void afterConnectionEstablished(WebSocketSession session) {
        long channelId = channelIdOf(session);
        rooms.compute(channelId, (id, connections) -> {
            if (connections == null) {
                connections = new ConcurrentHashMap<>();
                listenerContainer.addMessageListener(this, new ChannelTopic(CHAT_CHANNEL_PREFIX + id));
            }
            connections.put(session.getId(), new ConcurrentWebSocketSessionDecorator(
                    session, SEND_TIME_LIMIT_MS, BUFFER_SIZE_LIMIT_BYTES));
            return connections;
        });
    }

    @Override
    protected void handleTextMessage(WebSocketSession session, TextMessage message) {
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
            String text = normalize(body.get("text").textValue());
            if (visibleLength(text) < 1 || visibleLength(text) > 200) {
                sendError(session, "INVALID_MESSAGE", "메시지는 1~200자여야 합니다");
                return;
            }
            long channelId = channelIdOf(session);
            boolean streamer = memberId.equals(session.getAttributes().get("channelOwnerId"));
            ChatSendResult result = chatService.send(channelId, memberId, sessionId, text, streamer);
            if (result == ChatSendResult.LOGIN_REQUIRED) {
                sendError(session, "LOGIN_REQUIRED", "로그인이 필요합니다");
            } else if (result == ChatSendResult.BROADCAST_ENDED) {
                sendError(session, "BROADCAST_ENDED", "방송이 종료되었습니다");
            }
        } catch (JsonProcessingException e) {
            sendError(session, "INVALID_MESSAGE", "메시지는 1~200자여야 합니다");
        }
    }

    @Override
    public void afterConnectionClosed(WebSocketSession session, CloseStatus status) {
        long channelId = channelIdOf(session);
        rooms.computeIfPresent(channelId, (id, connections) -> {
            connections.remove(session.getId());
            if (connections.isEmpty()) {
                listenerContainer.removeMessageListener(this, new ChannelTopic(CHAT_CHANNEL_PREFIX + id));
                return null;
            }
            return connections;
        });
    }

    @Override
    public void onMessage(Message message, byte[] pattern) {
        String channel = new String(message.getChannel(), StandardCharsets.UTF_8);
        long channelId = Long.parseLong(channel.substring(CHAT_CHANNEL_PREFIX.length()));
        Map<String, ConcurrentWebSocketSessionDecorator> connections = rooms.get(channelId);
        if (connections == null) {
            return;
        }

        TextMessage chatMessage = new TextMessage(new String(message.getBody(), StandardCharsets.UTF_8));
        for (ConcurrentWebSocketSessionDecorator connection : connections.values()) {
            try {
                if (connection.isOpen()) {
                    connection.sendMessage(chatMessage);
                }
            } catch (IOException e) {
                try {
                    connection.close(CloseStatus.SERVER_ERROR);
                } catch (IOException ignored) {
                    // The socket is already unusable.
                }
            }
        }
    }

    private void sendError(WebSocketSession session, String code, String message) {
        try {
            session.sendMessage(new TextMessage(objectMapper.writeValueAsString(
                    new ChatError("ERROR", code, message))));
        } catch (IOException e) {
            try {
                session.close(CloseStatus.SERVER_ERROR);
            } catch (IOException ignored) {
                // The socket is already unusable.
            }
        }
    }

    private static String normalize(String text) {
        return text.replaceAll("\\p{Cc}", " ").trim();
    }

    private static int visibleLength(String text) {
        BreakIterator iterator = BreakIterator.getCharacterInstance(Locale.ROOT);
        iterator.setText(text);
        int length = 0;
        iterator.first();
        while (iterator.next() != BreakIterator.DONE) {
            length++;
        }
        return length;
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

    private record ChatError(String type, String code, String message) {
    }
}
