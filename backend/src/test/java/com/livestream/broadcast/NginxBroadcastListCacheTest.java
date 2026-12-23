package com.livestream.broadcast;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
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
            // 가짜 Spring의 답은 요청마다 다르다. snapshot 요청의 응답이 $uri 키에 담기면 바로 다음 첫 묶음 요청이 같은 답을 받는다
            String snapshotBody = get("/api/broadcasts?snapshot=3&offset=20").body();

            assertThat(get("/api/broadcasts").body()).isNotEqualTo(snapshotBody);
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
            // 캐시가 만료될 때까지 최대 10초 다시 묻는다. 도커 가상 머신의 시계가 뒤로 가면 1초짜리 캐시도 더 오래 남는다
            long deadline = System.nanoTime() + Duration.ofSeconds(10).toNanos();
            String status = cacheStatus("/api/broadcasts");
            while ("HIT".equals(status) && System.nanoTime() < deadline) {
                Thread.sleep(200);
                status = cacheStatus("/api/broadcasts");
            }

            assertThat(status).isEqualTo("EXPIRED");
        }

        // 위 테스트는 만료를 10초까지 기다리므로 캐시 시간이 길어져도 통과한다. 시간은 설정에서 바로 확인한다
        @Test
        @DisplayName("should keep only 200 answers and for 1 second in the location of /api/broadcasts")
        void keepsAnswersForOneSecond() throws Exception {
            List<String> location = Files.readAllLines(NGINX_CONF).stream()
                    .map(String::strip)
                    .dropWhile(line -> !line.equals("location = /api/broadcasts {"))
                    .takeWhile(line -> !line.equals("}"))
                    .toList();

            assertThat(location).filteredOn(line -> line.startsWith("proxy_cache_valid"))
                    .containsExactly("proxy_cache_valid 200 1s;");
        }

        @Test
        @DisplayName("should answer from the same cache entry when an unrelated query parameter is added")
        void ignoresUnrelatedQuery() throws Exception {
            cacheStatus("/api/broadcasts");

            assertThat(cacheStatus("/api/broadcasts?x=1")).isEqualTo("HIT");
        }
    }
}
