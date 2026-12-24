package com.livestream.common.redis;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.RedisConnectionFailureException;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

class RedisUnavailableFilterTest {

    private final RedisUnavailableFilter filter = new RedisUnavailableFilter();
    private final MockHttpServletResponse response = new MockHttpServletResponse();

    private void run(FilterChain chain) throws Exception {
        filter.doFilter(new MockHttpServletRequest(), response, chain);
    }

    private void expectUnavailable() throws Exception {
        assertThat(response.getStatus()).isEqualTo(503);
        assertThat(response.getContentAsString())
                .isEqualTo("{\"code\":\"SERVICE_UNAVAILABLE\",\"message\":\"잠시 후 다시 시도해 주세요\"}");
    }

    @Nested
    @DisplayName("doFilter")
    class DoFilter {

        @Test
        @DisplayName("should answer 503 when the session cannot be read from Redis")
        void sessionFails() throws Exception {
            run((request, res) -> {
                throw new RedisConnectionFailureException("offline");
            });

            expectUnavailable();
        }

        @Test
        @DisplayName("should answer 503 when a controller fails because of Redis")
        void controllerFails() throws Exception {
            run((request, res) -> {
                throw new ServletException("Request processing failed", new RedisConnectionFailureException("offline"));
            });

            expectUnavailable();
        }

        @Test
        @DisplayName("should replace an unsent body with the 503 body when the session cannot be saved to Redis")
        void replacesUnsentBody() throws Exception {
            run((request, res) -> {
                res.getOutputStream().print("{\"balance\":700}");
                throw new RedisConnectionFailureException("offline");
            });

            expectUnavailable();
        }

        @Test
        @DisplayName("should rethrow the same exception when the failure is not from Redis")
        void rethrowsOthers() {
            ServletException failure = new ServletException("Request processing failed", new IllegalStateException("bug"));

            assertThatThrownBy(() -> run((request, res) -> {
                throw failure;
            })).isSameAs(failure);
        }

        @Test
        @DisplayName("should rethrow the Redis failure when the response has already been sent")
        void rethrowsAfterCommit() {
            RedisConnectionFailureException failure = new RedisConnectionFailureException("offline");

            assertThatThrownBy(() -> run((request, res) -> {
                res.flushBuffer();
                throw failure;
            })).isSameAs(failure);
        }
    }
}
