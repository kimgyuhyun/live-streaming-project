package com.livestream.chat;

import org.springframework.stereotype.Component;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;
import org.springframework.web.socket.handler.TextWebSocketHandler;

@Component
class ChatWebSocketHandler extends TextWebSocketHandler {

    ChatWebSocketHandler(ChatService chatService) {
    }

    @Override
    public void afterConnectionEstablished(WebSocketSession session) {
        throw new UnsupportedOperationException("not implemented");
    }

    @Override
    protected void handleTextMessage(WebSocketSession session, TextMessage message) {
        throw new UnsupportedOperationException("not implemented");
    }

    @Override
    public void afterConnectionClosed(WebSocketSession session, CloseStatus status) {
        throw new UnsupportedOperationException("not implemented");
    }
}
