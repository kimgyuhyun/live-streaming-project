package com.livestream.chat;

import com.livestream.channel.ChannelMapper;
import java.util.List;
import java.util.Map;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.server.ServerHttpRequest;
import org.springframework.http.server.ServerHttpResponse;
import org.springframework.stereotype.Component;
import org.springframework.web.socket.WebSocketHandler;
import org.springframework.web.socket.server.HandshakeInterceptor;

@Component
class ChatHandshakeInterceptor implements HandshakeInterceptor {

    ChatHandshakeInterceptor(@Value("${app.allowed-origins}") List<String> allowedOrigins,
                             ChannelMapper channelMapper) {
    }

    @Override
    public boolean beforeHandshake(ServerHttpRequest request, ServerHttpResponse response,
                                   WebSocketHandler handler, Map<String, Object> attributes) {
        throw new UnsupportedOperationException("not implemented");
    }

    @Override
    public void afterHandshake(ServerHttpRequest request, ServerHttpResponse response,
                               WebSocketHandler handler, Exception exception) {
        throw new UnsupportedOperationException("not implemented");
    }
}
