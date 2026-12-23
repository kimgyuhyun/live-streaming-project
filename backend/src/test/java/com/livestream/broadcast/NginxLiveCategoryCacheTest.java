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
import java.util.function.Predicate;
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

// 카테고리 숫자 1초 캐시(#165)를 실제 nginx로 본다(NginxBroadcastListCacheTest와 같은 방식).
// 테스트끼리 캐시 항목을 같이 쓰므로 각 테스트는 자기가 보낸 요청의 응답만 견준다
class NginxLiveCategoryCacheTest {

    private static final String IMAGE = "nginx:1.30.7-alpine";   // infra/nginx/Dockerfile과 같은 이미지
    // gradle은 backend/에서 테스트를 돌린다
    private static final Path NGINX_CONF = Path.of("..", "infra", "nginx", "nginx.conf");
    private static final String PATH = "/api/broadcasts/categories";

    // 답마다 받은 주소와 새 번호를 싣는다. X-Fail이 붙은 요청에는 503을 준다
    private static final String FAKE_SPRING_CONF = """
            server {
                listen 8080;
                default_type application/json;
                location / {
                    add_header Cache-Control "no-cache, no-store, max-age=0, must-revalidate" always;
                    add_header Expires 0 always;
                    if ($http_x_fail) {
                        return 503;
                    }
                    return 200 '$uri $request_id';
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

    private static HttpResponse<String> get(String path, String... headers) throws Exception {
        URI uri = URI.create("http://" + edge.getHost() + ":" + edge.getMappedPort(80) + path);
        HttpRequest.Builder request = HttpRequest.newBuilder(uri).GET();
        if (headers.length > 0) {
            request.headers(headers);
        }
        return HTTP.send(request.build(), HttpResponse.BodyHandlers.ofString());
    }

    // 조건에 맞는 답이 올 때까지 최대 10초 다시 묻는다. 도커 가상 머신의 시계가 뒤로 가면 1초짜리 캐시도 더 오래 남는다
    private static HttpResponse<String> getUntil(Predicate<HttpResponse<String>> done, String... headers)
            throws Exception {
        long deadline = System.nanoTime() + Duration.ofSeconds(10).toNanos();
        HttpResponse<String> response = get(PATH, headers);
        while (!done.test(response) && System.nanoTime() < deadline) {
            Thread.sleep(200);
            response = get(PATH, headers);
        }
        return response;
    }

    private static String cacheStatus(HttpResponse<String> response) {
        return response.headers().firstValue("X-Cache-Status").orElse(null);
    }

    @Nested
    @DisplayName("nginx live category cache")
    class LiveCategoryCache {

        @Test
        @DisplayName("should answer from the cache when the categories are requested again within 1 second")
        void answersFromCache() throws Exception {
            get(PATH);

            assertThat(cacheStatus(get(PATH))).isEqualTo("HIT");
        }

        @Test
        @DisplayName("should answer from the same cache entry when ?x=1 is added to the categories request")
        void ignoresQuery() throws Exception {
            get(PATH);

            assertThat(cacheStatus(get(PATH + "?x=1"))).isEqualTo("HIT");
        }

        @Test
        @DisplayName("should get a new answer from Spring when the cached categories have expired")
        void asksSpringAgain() throws Exception {
            get(PATH);
            String cached = get(PATH).body();

            HttpResponse<String> later = getUntil(response -> !"HIT".equals(cacheStatus(response)));

            assertThat(cacheStatus(later)).isEqualTo("EXPIRED");
            assertThat(later.body()).startsWith(PATH + " ").isNotEqualTo(cached);
        }

        // 위 테스트는 만료를 10초까지 기다리므로 캐시 시간이 길어져도 통과한다. 시간은 설정에서 바로 확인한다
        @Test
        @DisplayName("should keep only 200 answers and for 1 second in the location of the categories")
        void keepsAnswersForOneSecond() throws Exception {
            List<String> location = Files.readAllLines(NGINX_CONF).stream()
                    .map(String::strip)
                    .dropWhile(line -> !line.equals("location = " + PATH + " {"))
                    .takeWhile(line -> !line.equals("}"))
                    .toList();

            assertThat(location).filteredOn(line -> line.startsWith("proxy_cache_valid"))
                    .containsExactly("proxy_cache_valid 200 1s;");
        }

        @Test
        @DisplayName("should keep the cached answers of /api/broadcasts and /api/broadcasts/categories apart when both are cached")
        void keepsAnswersApart() throws Exception {
            get("/api/broadcasts");
            get(PATH);

            HttpResponse<String> list = get("/api/broadcasts");
            HttpResponse<String> categories = get(PATH);

            assertThat(cacheStatus(list)).isEqualTo("HIT");
            assertThat(cacheStatus(categories)).isEqualTo("HIT");
            assertThat(list.body()).startsWith("/api/broadcasts ");
            assertThat(categories.body()).startsWith(PATH + " ");
        }

        @Test
        @DisplayName("should not store a 503 when Spring fails")
        void doesNotStoreFailure() throws Exception {
            // 앞 테스트가 담은 200이 남아 있으면 실패 요청이 Spring까지 가지 않는다. 만료되어 503이 올 때까지 묻는다
            assertThat(getUntil(response -> response.statusCode() == 503, "X-Fail", "1").statusCode()).isEqualTo(503);

            HttpResponse<String> next = get(PATH);

            assertThat(next.statusCode()).isEqualTo(200);
            assertThat(cacheStatus(next)).isIn("MISS", "EXPIRED");
        }
    }
}
