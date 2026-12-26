package com.livestream.member;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.Network;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.images.builder.Transferable;
import org.testcontainers.utility.MountableFile;

// 회사에서 돌아온 주소의 인가 코드와 state가 nginx 기록에 남지 않는지 실제 nginx로 본다. 구성은 NginxHlsAccessLogTest와 같다.
// 공식 이미지는 접속 기록과 오류 기록을 모두 컨테이너 로그로 보낸다
class NginxSocialCallbackTest {

    private static final String IMAGE = "nginx:1.30.7-alpine";   // infra/nginx/Dockerfile과 같은 이미지
    private static final Path NGINX_CONF = Path.of("..", "infra", "nginx", "nginx.conf");
    private static final String CALLBACK = "/api/auth/social/google/callback";

    // 받은 주소를 그대로 돌려주는 가짜 Spring. 카카오로 온 요청은 답하지 않고 연결을 끊는다
    private static final String FAKE_SPRING_CONF = """
            server {
                listen 8080;
                location /api/auth/social/kakao/ { return 444; }
                location / { return 200 '$request_uri'; }
            }
            """;

    private static final HttpClient HTTP = HttpClient.newHttpClient();

    private static Network network;
    private static GenericContainer<?> fakeSpring;
    private static GenericContainer<?> edge;

    @BeforeAll
    static void startNginx() {
        network = Network.newNetwork();
        fakeSpring = new GenericContainer<>(IMAGE)
                .withNetwork(network)
                .withNetworkAliases("api-1", "api-2", "mediamtx")
                .withCopyToContainer(Transferable.of(FAKE_SPRING_CONF), "/etc/nginx/conf.d/default.conf")
                .withExposedPorts(8080)
                .waitingFor(Wait.forListeningPort());
        fakeSpring.start();
        edge = new GenericContainer<>(IMAGE)
                .withNetwork(network)
                .withCopyToContainer(MountableFile.forHostPath(NGINX_CONF), "/etc/nginx/conf.d/default.conf")
                .withExposedPorts(80)
                .waitingFor(Wait.forListeningPort());
        edge.start();
    }

    @AfterAll
    static void stopNginx() {
        edge.stop();
        fakeSpring.stop();
        network.close();
    }

    private static CompletableFuture<HttpResponse<String>> send(String path) {
        URI uri = URI.create("http://" + edge.getHost() + ":" + edge.getMappedPort(80) + path);
        return HTTP.sendAsync(HttpRequest.newBuilder(uri).build(), HttpResponse.BodyHandlers.ofString());
    }

    // 요청을 몰아 보내는 테스트가 먼저 돌았으면 한동안 429가 온다. 앱까지 갔을 때의 응답을 돌려준다
    private static HttpResponse<String> sendUntilPassed(String path) {
        return await().atMost(Duration.ofSeconds(10)).pollInterval(Duration.ofMillis(300))
                .until(() -> send(path).join(), response -> response.statusCode() != 429);
    }

    // 뒤에 보낸 요청의 기록까지 잡힌 다음에 본다
    private static String logsAfter(String marker) {
        send("/index.html?" + marker).join();
        await().atMost(Duration.ofSeconds(10)).until(() -> edge.getLogs().contains("/index.html?" + marker));
        return edge.getLogs();
    }

    @Nested
    @DisplayName("nginx social callback")
    class Callback {

        @Test
        @DisplayName("should log the path without the query and still pass the query to the app when a provider returns")
        void hidesQuery() {
            String query = "?code=okCode1234&state=okState1234";

            HttpResponse<String> response = sendUntilPassed(CALLBACK + query);

            assertThat(response.statusCode()).isEqualTo(200);
            assertThat(response.body()).isEqualTo(CALLBACK + query);
            assertThat(logsAfter("ok=1")).contains("\"GET " + CALLBACK + " HTTP/1.1\" 200")
                    .doesNotContain("okCode1234", "okState1234");
        }

        @Test
        @DisplayName("should leave no query in the access and error logs when the return is rate limited")
        void hidesQueryWhenRateLimited() {
            List<CompletableFuture<HttpResponse<String>>> responses = new ArrayList<>();
            for (int i = 0; i < 120; i++) {
                responses.add(send(CALLBACK + "?code=manyCode1234&state=manyState1234"));
            }

            assertThat(responses.stream().map(response -> response.join().statusCode())).contains(429);
            assertThat(logsAfter("many=1")).contains("\"GET " + CALLBACK + " HTTP/1.1\" 429")
                    .doesNotContain("manyCode1234", "manyState1234");
        }

        @Test
        @DisplayName("should leave no query in the access and error logs when the app does not answer")
        void hidesQueryWhenAppIsDown() {
            String path = "/api/auth/social/kakao/callback";

            assertThat(sendUntilPassed(path + "?code=downCode1234&state=downState1234").statusCode()).isEqualTo(502);

            assertThat(logsAfter("down=1")).contains("\"GET " + path + " HTTP/1.1\" 502")
                    .doesNotContain("downCode1234", "downState1234");
        }
    }
}
