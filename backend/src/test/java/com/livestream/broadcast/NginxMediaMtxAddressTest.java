package com.livestream.broadcast;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Path;
import java.time.Duration;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.Network;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.images.builder.Transferable;
import org.testcontainers.utility.MountableFile;

// MediaMTX 컨테이너를 다시 만들어 주소가 바뀌어도 재생이 이어지는지 실제 nginx로 본다. 구성은 NginxHlsAccessLogTest와 같다
class NginxMediaMtxAddressTest {

    private static final String IMAGE = "nginx:1.30.7-alpine";   // infra/nginx/Dockerfile과 같은 이미지
    private static final Path NGINX_CONF = Path.of("..", "infra", "nginx", "nginx.conf");
    private static final String FAKE_MEDIAMTX_CONF = """
            server {
                listen 8888;
                location / { return 200 '$request_uri'; }
            }
            """;

    private static final HttpClient HTTP = HttpClient.newHttpClient();

    private static GenericContainer<?> fakeMediaMtx(Network network) {
        GenericContainer<?> mediaMtx = new GenericContainer<>(IMAGE)
                .withNetwork(network)
                .withNetworkAliases("mediamtx")
                .withCopyToContainer(Transferable.of(FAKE_MEDIAMTX_CONF), "/etc/nginx/conf.d/default.conf")
                .withExposedPorts(8888)
                .waitingFor(Wait.forListeningPort());
        mediaMtx.start();
        return mediaMtx;
    }

    private static String addressOf(GenericContainer<?> container) {
        return container.getContainerInfo().getNetworkSettings().getNetworks().values().iterator().next().getIpAddress();
    }

    private static int play(GenericContainer<?> edge) throws Exception {
        URI uri = URI.create("http://" + edge.getHost() + ":" + edge.getMappedPort(80) + "/hls/live/7/index.m3u8");
        return HTTP.send(HttpRequest.newBuilder(uri).build(), HttpResponse.BodyHandlers.discarding()).statusCode();
    }

    @Nested
    @DisplayName("nginx /hls/")
    class Hls {

        @Test
        @DisplayName("should reach MediaMTX again within 15 seconds without an nginx restart when its container comes back with another address")
        void followsNewAddress() throws Exception {
            try (Network network = Network.newNetwork();
                 GenericContainer<?> first = fakeMediaMtx(network);
                 GenericContainer<?> edge = new GenericContainer<>(IMAGE)
                         .withNetwork(network)
                         .withCopyToContainer(MountableFile.forHostPath(NGINX_CONF), "/etc/nginx/conf.d/default.conf")
                         .withExposedPorts(80)
                         .waitingFor(Wait.forListeningPort())) {
                edge.start();
                await().atMost(Duration.ofSeconds(15)).until(() -> play(edge) == 200);
                String firstAddress = addressOf(first);
                first.stop();

                // 비어 있는 옛 주소를 다른 컨테이너가 먼저 차지한다
                try (GenericContainer<?> other = new GenericContainer<>(IMAGE).withNetwork(network)
                        .withCommand("sleep", "infinity")) {
                    other.start();
                    // 이름이 없는 시간을 nginx의 조회 주기(10초)보다 길게 두어, 그 사이 조회가 한 번은 실패하게 한다
                    Thread.sleep(Duration.ofSeconds(12));
                    try (GenericContainer<?> second = fakeMediaMtx(network)) {
                        assertThat(addressOf(second)).isNotEqualTo(firstAddress);

                        await().atMost(Duration.ofSeconds(15)).until(() -> play(edge) == 200);
                    }
                }
            }
        }
    }
}
