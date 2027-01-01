package com.livestream.broadcast;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Path;
import java.time.Duration;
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

// 시청 주소의 번호(#179)가 접속 기록에 남지 않는지 실제 nginx로 본다. 구성은 NginxChannelCacheTest와 같다
class NginxHlsAccessLogTest {

    private static final String IMAGE = "nginx:1.30.7-alpine";   // infra/nginx/Dockerfile과 같은 이미지
    private static final Path NGINX_CONF = Path.of("..", "infra", "nginx", "nginx.conf");
    private static final String VIEWER = "viewerNumber0123456789";
    private static final String PLAY = "playNumber012345678901";

    // 받은 주소를 그대로 돌려주는 가짜 MediaMTX
    private static final String FAKE_MEDIAMTX_CONF = """
            server {
                listen 8888;
                location / { return 200 '$request_uri'; }
            }
            """;

    private static final HttpClient HTTP = HttpClient.newHttpClient();

    private static Network network;
    private static GenericContainer<?> fakeMediaMtx;
    private static GenericContainer<?> edge;

    @BeforeAll
    static void startNginx() {
        network = Network.newNetwork();
        fakeMediaMtx = new GenericContainer<>(IMAGE)
                .withNetwork(network)
                .withNetworkAliases("api-1", "api-2", "mediamtx")
                .withCopyToContainer(Transferable.of(FAKE_MEDIAMTX_CONF), "/etc/nginx/conf.d/default.conf")
                .withExposedPorts(8888)
                .waitingFor(Wait.forListeningPort());
        fakeMediaMtx.start();
        edge = new GenericContainer<>(IMAGE)
                .withNetwork(network)
                .withCopyToContainer(MountableFile.forHostPath(NGINX_CONF), "/etc/nginx/conf.d/default.conf")
                .withExposedPorts(80)
                .waitingFor(Wait.forListeningPort());
        edge.start();
        // nginx는 뜬 뒤에 mediamtx 이름을 찾는다. 찾기 전의 요청은 502다
        await().atMost(Duration.ofSeconds(15)).until(() -> get("/hls/ready").equals("/ready"));
    }

    @AfterAll
    static void stopNginx() {
        edge.stop();
        fakeMediaMtx.stop();
        network.close();
    }

    private static String get(String path) throws Exception {
        URI uri = URI.create("http://" + edge.getHost() + ":" + edge.getMappedPort(80) + path);
        return HTTP.send(HttpRequest.newBuilder(uri).build(), HttpResponse.BodyHandlers.ofString()).body();
    }

    @Nested
    @DisplayName("nginx /hls/")
    class Hls {

        @Test
        @DisplayName("should log the path without the query and still pass the query to MediaMTX when a playlist is requested with v and p")
        void hidesQueryFromAccessLog() throws Exception {
            String query = "?v=" + VIEWER + "&p=" + PLAY;

            assertThat(get("/hls/live/7/index.m3u8" + query)).isEqualTo("/live/7/index.m3u8" + query);
            get("/index.html?other=kept");

            // 뒤에 보낸 요청의 기록까지 잡힌 다음에 본다. 다른 경로의 기록은 ? 뒤를 그대로 적는다
            await().atMost(Duration.ofSeconds(10)).until(() -> edge.getLogs().contains("/index.html?other=kept"));
            assertThat(edge.getLogs()).contains("\"GET /hls/live/7/index.m3u8 HTTP/1.1\" 200")
                    .doesNotContain(VIEWER, PLAY);
        }
    }
}
