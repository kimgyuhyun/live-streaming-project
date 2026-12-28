package com.livestream.chat;

import com.livestream.channel.Channel;
import com.livestream.channel.ChannelMapper;
import java.net.URI;
import java.security.Principal;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.http.server.ServerHttpRequest;
import org.springframework.http.server.ServerHttpResponse;
import org.springframework.http.server.ServletServerHttpRequest;
import org.springframework.stereotype.Component;
import org.springframework.web.socket.WebSocketHandler;
import org.springframework.web.socket.server.HandshakeInterceptor;

@Component
class ChatHandshakeInterceptor implements HandshakeInterceptor {

    private final List<String> allowedOrigins;
    private final ChannelMapper channelMapper;

    ChatHandshakeInterceptor(@Value("${app.allowed-origins}") List<String> allowedOrigins,
                             ChannelMapper channelMapper) {
        this.allowedOrigins = allowedOrigins;
        this.channelMapper = channelMapper;
    }

    @Override
    public boolean beforeHandshake(ServerHttpRequest request, ServerHttpResponse response,
                                   WebSocketHandler handler, Map<String, Object> attributes) {
        if (!allowedOrigins.contains(request.getHeaders().getOrigin())) {
            response.setStatusCode(HttpStatus.FORBIDDEN);
            return false;
        }

        Optional<Channel> channel = channelIdFrom(request.getURI()).flatMap(channelMapper::findById);
        if (channel.isEmpty()) {
            response.setStatusCode(HttpStatus.NOT_FOUND);
            return false;
        }

        Channel room = channel.get();
        attributes.put("channelId", room.getId());
        attributes.put("channelOwnerId", room.getMemberId());
        String query = request.getURI().getRawQuery();
        if (java.util.Arrays.asList(query.split("&")).contains("recent=true")) {
            attributes.put("recent", true);
        }
        Principal principal = request.getPrincipal();
        if (principal != null) {
            attributes.put("memberId", Long.parseLong(principal.getName()));
            if (request instanceof ServletServerHttpRequest servletRequest) {
                var session = servletRequest.getServletRequest().getSession(false);
                if (session != null) {
                    attributes.put("sessionId", session.getId());
                }
            }
        }
        return true;
    }

    @Override
    public void afterHandshake(ServerHttpRequest request, ServerHttpResponse response,
                               WebSocketHandler handler, Exception exception) {
    }

    private static Optional<Long> channelIdFrom(URI uri) {
        String query = uri.getRawQuery();
        if (query == null) {
            return Optional.empty();
        }
        for (String parameter : query.split("&")) {
            String[] pair = parameter.split("=", 2);
            if (pair.length == 2 && pair[0].equals("channelId")) {
                try {
                    return Optional.of(Long.parseLong(pair[1]));
                } catch (NumberFormatException e) {
                    return Optional.empty();
                }
            }
        }
        return Optional.empty();
    }
}
