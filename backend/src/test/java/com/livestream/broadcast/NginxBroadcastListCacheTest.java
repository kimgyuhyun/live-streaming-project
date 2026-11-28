package com.livestream.broadcast;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Path;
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

// 방송 목록 첫 묶음 1초 캐시(#41)는 실제 nginx로 본다(#29 NginxChannelCacheTest와 같은 방식).
// 저장소의 infra/nginx/nginx.conf를 그대로 넣은 입구 nginx 뒤에 가짜 Spring(nginx 하나에 api-1·api-2·mediamtx 별칭)을 둔다.
// 캐시 키가 하나(/api/broadcasts)라 테스트끼리 캐시를 같이 쓴다. 그래서 각 테스트는 "마지막 요청의 X-Cache-Status"만 본다
// — 앞 요청이 MISS든 HIT든 상관없이 결과가 같다. BYPASS·EXPIRED는 Spring까지 갔다는 뜻이다
class NginxBroadcastListCacheTest {

    private static final String IMAGE = "nginx:1.30.7-alpine";   // infra/nginx/Dockerfile과 같은 이미지
    // gradle은 backend/에서 테스트를 돌린다
    private static final Path NGINX_CONF = Path.of("..", "infra", "nginx", "nginx.conf");

    // Spring Security처럼 모든 응답에 no-store를 붙인다. 입구 nginx가 이것을 무시해야 담을 수 있다
    private static final String FAKE_SPRING_CONF = """
            server {
                listen 8080;
                default_type application/json;
                location / {
                    add_header Cache-Control "no-cache, no-store, max-age=0, must-revalidate";
                    add_header Expires 0;
                    return 200 '{"answer":"$request_id"}';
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

    private static HttpResponse<String> get(String path) throws Exception {
        URI uri = URI.create("http://" + edge.getHost() + ":" + edge.getMappedPort(80) + path);
        return HTTP.send(HttpRequest.newBuilder(uri).GET().build(), HttpResponse.BodyHandlers.ofString());
    }

    // 응답의 X-Cache-Status. 캐시를 거치지 않는 location이면 없다(null)
    private static String cacheStatus(String path) throws Exception {
        return get(path).headers().firstValue("X-Cache-Status").orElse(null);
    }

    @Nested
    @DisplayName("nginx broadcast list cache")
    class BroadcastListCache {

        @Test
        @DisplayName("should answer a second /api/broadcasts request within 1 second from the cache with X-Cache-Status HIT")
        void answersSecondRequestFromCache() throws Exception {
            cacheStatus("/api/broadcasts");

            assertThat(cacheStatus("/api/broadcasts")).isEqualTo("HIT");
        }

        @Test
        @DisplayName("should pass every request with snapshot to Spring without caching")
        void bypassesSnapshotRequests() throws Exception {
            cacheStatus("/api/broadcasts?snapshot=3&offset=20");

            assertThat(cacheStatus("/api/broadcasts?snapshot=3&offset=20")).isEqualTo("BYPASS");
        }

        @Test
        @DisplayName("should not store a response to a request with snapshot in the first-batch cache")
        void doesNotStoreSnapshotResponses() throws Exception {
            // 앞 테스트가 담은 첫 묶음이 만료되게 기다린다. 그 뒤 snapshot 요청의 응답이 $uri 키에 담기면 다음 첫 묶음 요청이 HIT가 된다
            Thread.sleep(2100);
            get("/api/broadcasts?snapshot=3&offset=20");

            HttpResponse<String> first = get("/api/broadcasts");

            assertThat(first.headers().firstValue("X-Cache-Status").orElse(null)).isNotEqualTo("HIT");
        }

        @Test
        @DisplayName("should pass a request with offset but no snapshot to Spring without caching")
        void bypassesOffsetRequests() throws Exception {
            cacheStatus("/api/broadcasts?offset=20");

            assertThat(cacheStatus("/api/broadcasts?offset=20")).isEqualTo("BYPASS");
        }

        @Test
        @DisplayName("should ask Spring again when /api/broadcasts is requested after 1 second")
        void asksSpringAgainAfterOneSecond() throws Exception {
            cacheStatus("/api/broadcasts");
            // nginx의 캐시 시각은 초 단위라 1초 캐시가 1~2초 남는다. 2초를 넘겨 확실히 지나게 한다
            Thread.sleep(2100);

            assertThat(cacheStatus("/api/broadcasts")).isEqualTo("EXPIRED");
        }

        @Test
        @DisplayName("should answer from the same cache entry when an unrelated query parameter is added")
        void ignoresUnrelatedQuery() throws Exception {
            cacheStatus("/api/broadcasts");

            assertThat(cacheStatus("/api/broadcasts?x=1")).isEqualTo("HIT");
        }
    }
}
