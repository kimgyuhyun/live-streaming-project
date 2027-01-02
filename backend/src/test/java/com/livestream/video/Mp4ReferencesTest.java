package com.livestream.video;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.sun.net.httpserver.HttpServer;
import java.net.InetSocketAddress;
import java.net.http.HttpClient;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

class Mp4ReferencesTest {

    // 한 번에 받는 크기와 같아서 상자 하나를 확인할 때마다 요청이 한 번 나간다
    private static final int BOX = 16384;

    private final AtomicInteger requests = new AtomicInteger();
    private HttpServer server;

    // 파일을 만들지 않고, 요청한 위치가 상자의 시작이면 그 머리만 채워 답한다
    @BeforeEach
    void startServer() throws Exception {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            try (exchange) {
                requests.incrementAndGet();
                String[] bounds = exchange.getRequestHeaders().getFirst("Range").substring(6).split("-");
                long from = Long.parseLong(bounds[0]);
                var body = ByteBuffer.allocate((int) (Long.parseLong(bounds[1]) - from + 1));
                if (from % BOX == 0) {
                    body.putInt(BOX).put((from == 0 ? "ftyp" : "free").getBytes(StandardCharsets.US_ASCII));
                }
                exchange.sendResponseHeaders(206, body.capacity());
                exchange.getResponseBody().write(body.array());
            }
        });
        server.start();
    }

    @AfterEach
    void stopServer() {
        server.stop(0);
    }

    private void check(int boxes) {
        try (var client = HttpClient.newHttpClient()) {
            new Mp4References(client, "http://127.0.0.1:" + server.getAddress().getPort() + "/")
                    .check((long) boxes * BOX);
        }
    }

    @Nested
    @DisplayName("check")
    class Check {

        @Test
        @DisplayName("should accept the file when checking it takes 5000 requests")
        void acceptsLimit() {
            check(5000);

            assertThat(requests).hasValue(5000);
        }

        @Test
        @DisplayName("should reject with INVALID_FORMAT without sending request 5001 when checking the file takes 5001 requests")
        void rejectsOverLimit() {
            assertThatThrownBy(() -> check(5001))
                    .isInstanceOf(Mp4Inspection.Rejected.class).hasMessage("INVALID_FORMAT");

            assertThat(requests).hasValue(5000);
        }
    }
}
