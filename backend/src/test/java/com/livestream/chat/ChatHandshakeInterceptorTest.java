package com.livestream.chat;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.livestream.channel.Channel;
import com.livestream.channel.ChannelMapper;
import java.util.HashMap;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.http.server.ServletServerHttpRequest;
import org.springframework.http.server.ServletServerHttpResponse;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.web.socket.handler.TextWebSocketHandler;

class ChatHandshakeInterceptorTest {

    private static final String ALLOWED_ORIGIN = "http://localhost:8000";

    private final ChannelMapper channelMapper = mock(ChannelMapper.class);
    private final ChatHandshakeInterceptor interceptor =
            new ChatHandshakeInterceptor(List.of(ALLOWED_ORIGIN), channelMapper);

    private MockHttpServletRequest request(String origin) {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/ws/chat");
        request.setRequestURI("/ws/chat");
        request.setQueryString("channelId=7");
        request.addHeader("Origin", origin);
        request.setServerName("localhost");
        request.setScheme("http");
        return request;
    }

    private boolean beforeHandshake(String origin, MockHttpServletResponse response) throws Exception {
        return interceptor.beforeHandshake(new ServletServerHttpRequest(request(origin)),
                new ServletServerHttpResponse(response), new TextWebSocketHandler() { }, new HashMap<>());
    }

    private Channel channel() {
        Channel channel = new Channel(1, "하늘", "");
        channel.setId(7L);
        return channel;
    }

    @Nested
    @DisplayName("ChatHandshakeInterceptor.beforeHandshake")
    class BeforeHandshake {

        @Test
        @DisplayName("should accept a chat connection when the Origin is allowed and the channel exists")
        void acceptsAllowedOrigin() throws Exception {
            when(channelMapper.findById(7)).thenReturn(Optional.of(channel()));

            boolean accepted = beforeHandshake(ALLOWED_ORIGIN, new MockHttpServletResponse());

            assertThat(accepted).isTrue();
        }

        @Test
        @DisplayName("should store the channel owner on the connection after one channel lookup")
        void storesChannelOwner() {
            when(channelMapper.findById(7)).thenReturn(Optional.of(channel()));
            var attributes = new HashMap<String, Object>();

            interceptor.beforeHandshake(new ServletServerHttpRequest(request(ALLOWED_ORIGIN)),
                    new ServletServerHttpResponse(new MockHttpServletResponse()),
                    new TextWebSocketHandler() { }, attributes);

            assertThat(attributes).containsEntry("channelOwnerId", 1L);
            verify(channelMapper).findById(7);
        }

        @Test
        @DisplayName("should reject the connection with 403 when the Origin is not allowed")
        void rejectsDisallowedOrigin() throws Exception {
            MockHttpServletResponse response = new MockHttpServletResponse();

            boolean accepted = beforeHandshake("https://evil.example", response);

            assertThat(accepted).isFalse();
            assertThat(response.getStatus()).isEqualTo(HttpStatus.FORBIDDEN.value());
        }

        @Test
        @DisplayName("should reject the connection with 404 when the channel does not exist")
        void rejectsUnknownChannel() throws Exception {
            when(channelMapper.findById(7)).thenReturn(Optional.empty());
            MockHttpServletResponse response = new MockHttpServletResponse();

            boolean accepted = beforeHandshake(ALLOWED_ORIGIN, response);

            assertThat(accepted).isFalse();
            assertThat(response.getStatus()).isEqualTo(HttpStatus.NOT_FOUND.value());
        }
    }
}
