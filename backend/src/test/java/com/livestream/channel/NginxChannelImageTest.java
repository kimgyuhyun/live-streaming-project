package com.livestream.channel;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Path;
import java.util.List;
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

// 올린 이미지를 내주는 주소와 올리기 경로의 본문 상한(#177)을 실제 nginx로 본다. NginxChannelCacheTest와 같은 틀이다
class NginxChannelImageTest {

    private static final String IMAGE = "nginx:1.30.7-alpine";   // infra/nginx/Dockerfile과 같은 이미지
    // gradle은 backend/에서 테스트를 돌린다
    private static final Path NGINX_CONF = Path.of("..", "infra", "nginx", "nginx.conf");
    private static final String NAME = "abcdefghij_KLMNOP-1234";
    private static final byte[] JPEG = ChannelImageSamples.jpeg(80, 80);

    // 본문을 다 받은 뒤 받은 길이를 돌려준다
    private static final String FAKE_SPRING_CONF = """
            server {
                listen 8080;
                client_max_body_size 10m;
                location / {
                    return 200 'spring $content_length';
                }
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
                .withCopyToContainer(Transferable.of(JPEG), "/channel-images/" + NAME + ".jpg")
                .withCopyToContainer(Transferable.of(JPEG), "/channel-images/." + NAME + ".tmp")
                .withCopyToContainer(Transferable.of(JPEG), "/channel-images/" + NAME + ".png")
                .withCopyToContainer(Transferable.of(JPEG), "/channel-images/short.jpg")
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

    private static HttpRequest.Builder request(String path) {
        return HttpRequest.newBuilder(URI.create("http://" + edge.getHost() + ":" + edge.getMappedPort(80) + path));
    }

    @Nested
    @DisplayName("nginx /images")
    class Images {

        @Test
        @DisplayName("should serve a stored image as JPEG with a one-year immutable cache header and nosniff")
        void servesImage() throws Exception {
            HttpResponse<byte[]> response = HTTP.send(request("/images/" + NAME + ".jpg").build(),
                    HttpResponse.BodyHandlers.ofByteArray());

            assertThat(response.statusCode()).isEqualTo(200);
            assertThat(response.body()).isEqualTo(JPEG);
            assertThat(response.headers().allValues("Content-Type")).containsExactly("image/jpeg");
            assertThat(response.headers().allValues("Cache-Control"))
                    .containsExactly("public, max-age=31536000, immutable");
            assertThat(response.headers().allValues("X-Content-Type-Options")).containsExactly("nosniff");
        }

        @Test
        @DisplayName("should answer 404 for a temporary file, the folder and any other name")
        void hidesOthers() throws Exception {
            for (String path : List.of("/images", "/images/", "/images/." + NAME + ".tmp", "/images/" + NAME + ".png",
                    "/images/short.jpg", "/images/" + NAME, "/images/a/" + NAME + ".jpg", "/images/" + NAME + ".jpg/",
                    // 모양은 맞지만 없는 파일
                    "/images/zzzzzzzzzzzzzzzzzzzzzz.jpg")) {
                HttpResponse<Void> response = HTTP.send(request(path).build(), HttpResponse.BodyHandlers.discarding());

                assertThat(response.statusCode()).as(path).isEqualTo(404);
                assertThat(response.headers().firstValue("Cache-Control")).as(path).isEmpty();
            }
        }
    }

    @Nested
    @DisplayName("nginx /api/studio/images")
    class Upload {

        @Test
        @DisplayName("should pass a body of 1048576 bytes to Spring and reject 1048577 bytes with 413")
        void limitsBody() throws Exception {
            HttpResponse<String> accepted = HTTP.send(request("/api/studio/images/profile")
                    .PUT(HttpRequest.BodyPublishers.ofByteArray(new byte[1_048_576])).build(),
                    HttpResponse.BodyHandlers.ofString());
            HttpResponse<String> rejected = HTTP.send(request("/api/studio/images/profile")
                    .PUT(HttpRequest.BodyPublishers.ofByteArray(new byte[1_048_577])).build(),
                    HttpResponse.BodyHandlers.ofString());

            assertThat(accepted.statusCode()).isEqualTo(200);
            assertThat(accepted.body()).isEqualTo("spring 1048576");
            assertThat(rejected.statusCode()).isEqualTo(413);
        }
    }
}
