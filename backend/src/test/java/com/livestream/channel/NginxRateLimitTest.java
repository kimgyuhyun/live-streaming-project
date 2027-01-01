package com.livestream.channel;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.github.dockerjava.api.model.ContainerNetwork;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.testcontainers.DockerClientFactory;
import org.testcontainers.containers.Container.ExecResult;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.Network;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.images.builder.Transferable;
import org.testcontainers.utility.MountableFile;

// IP당 요청 수 제한(#31)은 실제 nginx로 본다. NginxChannelCacheTest와 같은 틀이다.
// 저장소의 infra/nginx/nginx.conf를 그대로 넣은 입구 nginx 뒤에 가짜 Spring(nginx 하나에 api-1·api-2·mediamtx 별칭)을 둔다.
// 요청은 호스트가 아니라 컨테이너 안의 curl로 보낸다. 출처 주소를 골라야 하기 때문이다.
//   edge 망(10.250.0.0/24, server-infra의 edge 대역)에서 보낸 X-Forwarded-For는 믿어야 하고,
//   outside 망에서 보낸 X-Forwarded-For는 믿지 않아야 한다.
// 가짜 Spring은 받은 요청을 "메서드 URI X-Forwarded-For" 한 줄씩 남긴다. 입구 nginx는 실제 사용자 IP를 X-Forwarded-For로 넘기므로
// 사용자 IP별로 Spring까지 간 횟수를 셀 수 있다.
// 테스트끼리 제한 영역을 같이 쓰므로 테스트마다 다른 사용자 IP를 쓴다(198.51.100.0/24, 문서용 대역)
class NginxRateLimitTest {

    private static final String IMAGE = "nginx:1.30.7-alpine";   // infra/nginx/Dockerfile과 같은 이미지. curl이 들어 있다
    // gradle은 backend/에서 테스트를 돌린다
    private static final Path NGINX_CONF = Path.of("..", "infra", "nginx", "nginx.conf");
    private static final String EDGE_SUBNET = "10.250.0.0/24";
    private static final String ENTRY = "http://entry";

    // 8888은 MediaMTX(HLS) 자리다. 로그인은 Spring의 로그인 시도 제한(#3)처럼 429를 준다
    private static final String FAKE_SPRING_CONF = """
            log_format count '$request_method $request_uri $http_x_forwarded_for';
            server {
                listen 8080;
                listen 8888;
                access_log /dev/stdout count;
                default_type application/json;
                location = /api/auth/login {
                    return 429 '{"code":"MEMBER_LOGIN_BLOCKED","message":"login blocked"}';
                }
                location / {
                    return 200 '{"answer":"$request_id"}';
                }
            }
            """;

    private static Network edgeNetwork;
    private static Network outsideNetwork;
    private static GenericContainer<?> fakeSpring;
    private static GenericContainer<?> entry;
    private static GenericContainer<?> edgeClient;
    private static GenericContainer<?> outsideClient;

    @BeforeAll
    static void startNginx() {
        edgeNetwork = Network.builder()
                .createNetworkCmdModifier(cmd -> cmd.withIpam(new com.github.dockerjava.api.model.Network.Ipam()
                        .withConfig(new com.github.dockerjava.api.model.Network.Ipam.Config().withSubnet(EDGE_SUBNET))))
                .build();
        outsideNetwork = Network.newNetwork();

        fakeSpring = new GenericContainer<>(IMAGE)
                .withNetwork(outsideNetwork)
                .withNetworkAliases("api-1", "api-2", "mediamtx")
                .withCopyToContainer(Transferable.of(FAKE_SPRING_CONF), "/etc/nginx/conf.d/default.conf")
                .withExposedPorts(8080)
                .waitingFor(Wait.forListeningPort());
        fakeSpring.start();

        // 가짜 Spring과 같은 망에서 먼저 띄우고 edge 망에 잇는다
        entry = new GenericContainer<>(IMAGE)
                .withNetwork(outsideNetwork)
                .withNetworkAliases("entry")
                .withCopyToContainer(MountableFile.forHostPath(NGINX_CONF), "/etc/nginx/conf.d/default.conf")
                .withExposedPorts(80)
                .waitingFor(Wait.forListeningPort());
        entry.start();
        DockerClientFactory.instance().client().connectToNetworkCmd()
                .withContainerId(entry.getContainerId())
                .withNetworkId(edgeNetwork.getId())
                .withContainerNetwork(new ContainerNetwork().withAliases("entry"))
                .exec();

        edgeClient = client(edgeNetwork);
        outsideClient = client(outsideNetwork);

        // nginx는 뜬 뒤에 가짜 Spring과 MediaMTX의 이름을 찾는다. 찾기 전의 요청은 502다
        await().atMost(Duration.ofSeconds(15)).until(() -> sendPaths("198.51.100.250",
                List.of("/api/example", "/hls/live/1/stream.m3u8")).equals(List.of(200, 200)));
    }

    // curl만 쓰는 컨테이너. 명령이 nginx가 아니면 이미지의 진입 스크립트가 그 명령을 그대로 실행한다
    private static GenericContainer<?> client(Network network) {
        GenericContainer<?> client = new GenericContainer<>(IMAGE)
                .withNetwork(network)
                .withCommand("sleep", "infinity");
        client.start();
        return client;
    }

    @AfterAll
    static void stopNginx() {
        outsideClient.stop();
        edgeClient.stop();
        entry.stop();
        fakeSpring.stop();
        outsideNetwork.close();
        edgeNetwork.close();
    }

    // 요청을 curl 하나로 잇달아 보낸다(연결을 다시 쓰므로 수십 건이 1초 안에 간다). 요청마다 X-Forwarded-For를 정한다(null이면 붙이지 않는다).
    // 응답 상태 코드를 보낸 순서대로 돌려준다
    private static List<Integer> sendAll(GenericContainer<?> client, String method, String path, List<String> forwardedFors)
            throws Exception {
        return sendAll(client, method, path, forwardedFors, List.of());
    }

    private static List<Integer> sendAll(GenericContainer<?> client, String method, String path, List<String> forwardedFors,
                                         List<String> prefix) throws Exception {
        List<String> command = new ArrayList<>(prefix);
        command.add("curl");
        for (int i = 0; i < forwardedFors.size(); i++) {
            if (i > 0) {
                command.add("--next");
            }
            command.addAll(List.of("-s", "-o", "/dev/null", "-w", "%{http_code}\\n", "-X", method));
            if (forwardedFors.get(i) != null) {
                command.addAll(List.of("-H", "X-Forwarded-For: " + forwardedFors.get(i)));
            }
            command.add(ENTRY + path);
        }
        ExecResult result = client.execInContainer(command.toArray(String[]::new));
        return result.getStdout().lines().map(Integer::valueOf).toList();
    }

    // 한 사용자 IP가 먼저 60건을 한꺼번에 보내 버스트를 다 쓰고, 같은 셸에서 이어서 interval초마다 한 건씩 n건을 보낸다.
    // 뒤쪽 n건의 상태 코드만 돌려준다. 각 요청은 interval만큼 기다린 뒤 보낸다(버스트 직후 바로 보내면 재충전 전이라 막힌다)
    private static List<Integer> pacedAfterBurst(String forwardedFor, int n, String interval) throws Exception {
        String url = ENTRY + "/api/channels/0021";
        StringBuilder burst = new StringBuilder("curl -s");
        for (int i = 0; i < 60; i++) {
            burst.append(" -o /dev/null -H 'X-Forwarded-For: ").append(forwardedFor).append("' ").append(url);
        }
        String script = burst + "; for i in $(seq " + n + "); do sleep " + interval + "; "
                + "curl -s -o /dev/null -w '%{http_code}\\n' -H 'X-Forwarded-For: " + forwardedFor + "' " + url + " & "
                + "done; wait";
        return edgeClient.execInContainer("sh", "-c", script).getStdout().lines().map(Integer::valueOf).toList();
    }

    // 한 사용자 IP가 같은 경로로 n건을 한꺼번에 보낸다
    private static List<Integer> burst(GenericContainer<?> client, String forwardedFor, String path, int n) throws Exception {
        return sendAll(client, "GET", path, Collections.nCopies(n, forwardedFor));
    }

    // 한 사용자 IP가 n건을 한꺼번에 보내고 같은 curl 실행에서 한 건을 더 보내 그 본문을 돌려준다.
    // exec를 따로 띄우면 그 사이(100~300ms)에 토큰이 다시 차 마지막 요청이 통과한다
    private static String bodyAfterBurst(GenericContainer<?> client, String forwardedFor, String path, int n) throws Exception {
        List<String> command = new ArrayList<>(List.of("curl"));
        for (int i = 0; i < n; i++) {
            command.addAll(List.of("-s", "-o", "/dev/null", "-H", "X-Forwarded-For: " + forwardedFor, ENTRY + path, "--next"));
        }
        command.addAll(List.of("-s", "-H", "X-Forwarded-For: " + forwardedFor, ENTRY + path));
        return client.execInContainer(command.toArray(String[]::new)).getStdout();
    }

    // 한 사용자 IP가 여러 주소를 적은 그대로 한꺼번에 보낸다(curl이 주소를 다듬지 않는다)
    private static List<Integer> sendPaths(String forwardedFor, List<String> paths) throws Exception {
        List<String> command = new ArrayList<>(List.of("curl", "-s", "--path-as-is", "-w", "%{http_code}\\n",
                "-H", "X-Forwarded-For: " + forwardedFor));
        for (String path : paths) {
            command.addAll(List.of("-o", "/dev/null", ENTRY + path));
        }
        return edgeClient.execInContainer(command.toArray(String[]::new)).getStdout().lines().map(Integer::valueOf).toList();
    }

    // startedAt부터 지금까지 한 IP가 영상을 열 수 있는 최대 건수. 1건 + 버스트 100 + 그동안 다시 차는 몫(초당 10건) + 여유 1건
    private static long mostOpeningsSince(long startedAt) {
        double seconds = (System.nanoTime() - startedAt) / 1e9;
        return 1 + 100 + (long) Math.ceil(10 * seconds) + 1;
    }

    // 응답 본문 하나
    private static String body(GenericContainer<?> client, String method, String forwardedFor, String path) throws Exception {
        return client.execInContainer("curl", "-s", "-X", method, "-H", "X-Forwarded-For: " + forwardedFor, ENTRY + path)
                .getStdout();
    }

    // 가짜 Spring이 이 사용자 IP로 받은 요청 수. 컨테이너 로그는 조금 늦게 넘어오므로 줄 수가 300ms 동안 더 늘지 않을 때까지 기다린다(최대 3초)
    private static long springCalls(String forwardedFor) throws InterruptedException {
        long previous = -1;
        long current = countLogLines(forwardedFor);
        for (int i = 0; i < 10 && current != previous; i++) {
            Thread.sleep(300);
            previous = current;
            current = countLogLines(forwardedFor);
        }
        return current;
    }

    private static long countLogLines(String forwardedFor) {
        return fakeSpring.getLogs().lines()
                .map(String::strip)
                .filter(line -> line.endsWith(" " + forwardedFor))
                .count();
    }

    @Nested
    @DisplayName("nginx rate limit")
    class RateLimit {

        @Test
        @DisplayName("should accept fifty webhook posts within one second and still rate limit the general API from that IP")
        void allowsWebhookBurstIndependentlyOfGeneralLimit() throws Exception {
            List<String> sameIp = Collections.nCopies(50, "198.51.100.18");
            List<Integer> webhooks = sendAll(edgeClient, "POST", "/api/webhooks/portone", sameIp,
                    List.of("timeout", "1"));
            List<Integer> ordinary = sendAll(edgeClient, "GET", "/api/example", sameIp, List.of("timeout", "1"));

            assertThat(webhooks).hasSize(50).containsOnly(200);
            assertThat(ordinary).hasSize(50).contains(429);
        }

        @Test
        @DisplayName("should answer every request with 200 when 50 viewers behind one IP poll at 10 requests per second for 5 seconds")
        void allowsPollingBehindOneIp() throws Exception {
            // 시청자 50명 × 5초에 한 번 = 초당 10건. 0.1초 간격으로 50건(5초)
            String script = "for i in $(seq 50); do "
                    + "curl -s -o /dev/null -w '%{http_code}\\n' -H 'X-Forwarded-For: 198.51.100.1' " + ENTRY + "/api/channels/21 & "
                    + "sleep 0.1; done; wait";

            List<Integer> statuses = edgeClient.execInContainer("sh", "-c", script).getStdout().lines()
                    .map(Integer::valueOf).toList();

            assertThat(statuses).hasSize(50).containsOnly(200);
        }

        @Test
        @DisplayName("should count requests by the X-Forwarded-For address when they come from the edge range")
        void countsByForwardedForFromEdge() throws Exception {
            // 같은 edge에서 온 사용자 A가 한도를 넘긴 바로 다음에 사용자 B가 보낸다.
            // curl 한 번으로 잇는다 — exec를 따로 띄우면 그 사이에 토큰이 다시 차 A와 B를 함께 세도 통과한다
            List<String> forwardedFors = new ArrayList<>(Collections.nCopies(60, "198.51.100.2"));
            forwardedFors.add("198.51.100.3");

            List<Integer> statuses = sendAll(edgeClient, "GET", "/api/channels/0021", forwardedFors);

            assertThat(statuses.getLast()).isEqualTo(200);
        }

        @Test
        @DisplayName("should not limit playlists and segments when one IP sends 300 of them at once")
        void doesNotLimitPlaylistsAndSegments() throws Exception {
            // 시청자 한 명이 몇 초마다 받는 요청이다. 영상을 여는 주소(index.m3u8)만 센다
            List<String> paths = new ArrayList<>();
            for (int i = 0; i < 150; i++) {
                paths.add("/hls/live/1/video1_stream.m3u8?_HLS_msn=" + i);
                paths.add("/hls/live/1/video1_seg" + i + ".mp4");
            }

            assertThat(sendPaths("198.51.100.4", paths)).hasSize(300).containsOnly(200);
        }

        @Test
        @DisplayName("should let 50 viewers behind one IP open the video at once")
        void allowsFiftyViewersToOpenAtOnce() throws Exception {
            // 영상을 한 번 여는 데 index.m3u8 요청이 두 번 간다(쿠키 확인 이동 포함)
            List<Integer> statuses = burst(edgeClient, "198.51.100.19", "/hls/live/1/index.m3u8", 100);

            assertThat(statuses).hasSize(100).containsOnly(200);
        }

        @Test
        @DisplayName("should answer 429 when one IP opens videos beyond 100 requests at once")
        void limitsOpeningVideos() throws Exception {
            long startedAt = System.nanoTime();
            List<Integer> statuses = burst(edgeClient, "198.51.100.20", "/hls/live/1/index.m3u8?v=1&p=2", 200);
            long most = mostOpeningsSince(startedAt);

            assertThat(statuses).hasSize(200).containsOnly(200, 429);
            assertThat(statuses.stream().filter(status -> status == 200).count()).isBetween(101L, most);
        }

        @Test
        @DisplayName("should count different spellings of the opening address together")
        void countsSpellingsOfOpeningAddressTogether() throws Exception {
            List<String> paths = new ArrayList<>();
            for (int i = 0; i < 50; i++) {
                paths.addAll(List.of("/hls/live/1//index.m3u8", "/hls/live/1/%69ndex.m3u8", "/hls/live%2F1/index%2Em3u8",
                        "/hls/live/2/../1/index.m3u8"));
            }

            long startedAt = System.nanoTime();
            List<Integer> statuses = sendPaths("198.51.100.21", paths);
            long most = mostOpeningsSince(startedAt);

            assertThat(statuses).hasSize(200).containsOnly(200, 429);
            assertThat(statuses.stream().filter(status -> status == 200).count()).isBetween(101L, most);
        }

        @Test
        @DisplayName("should open the video again one second after the limit rejected it")
        void opensAgainAfterOneSecond() throws Exception {
            // 플레이어는 실패하면 1초 뒤에 다시 연다. 다시 여는 데 요청 두 번이 든다
            String url = ENTRY + "/hls/live/1/index.m3u8";
            String open = "curl -s -H 'X-Forwarded-For: 198.51.100.22' -w '%{http_code}\\n'";
            String script = open + (" -o /dev/null " + url).repeat(150) + " | tail -n 1; sleep 1; "
                    + open + (" -o /dev/null " + url).repeat(2);

            List<Integer> statuses = edgeClient.execInContainer("sh", "-c", script).getStdout().lines()
                    .map(Integer::valueOf).toList();

            assertThat(statuses).containsExactly(429, 200, 200);
        }

        @Test
        @DisplayName("should answer every request with 200 when one IP that used its burst keeps polling at 8 requests per second for 5 seconds")
        void allowsSteadyPollingAfterBurst() throws Exception {
            // 버스트를 다 쓴 뒤에도 초당 10건 안쪽의 지속 폴링은 막지 않는다(AC 2, AC 검증 갭)
            List<Integer> statuses = pacedAfterBurst("198.51.100.14", 40, "0.125");

            assertThat(statuses).hasSize(40).containsOnly(200);
        }

        @Test
        @DisplayName("should answer at most 45 of 60 requests with 200 when one IP sends them at once")
        void capsBurst() throws Exception {
            // 1건 + 버스트 40 = 41건. 보내는 동안 다시 차는 몫(초당 10건)을 넉넉히 더해 45건까지 본다(AC 1, AC 검증 갭)
            List<Integer> statuses = burst(edgeClient, "198.51.100.12", "/api/channels/0021", 60);

            assertThat(statuses.stream().filter(status -> status == 200).count()).isLessThanOrEqualTo(45);
        }

        @Test
        @DisplayName("should reject requests with 429 when one IP that used its burst keeps sending 20 requests per second for 3 seconds")
        void limitsSteadyRateAfterBurst() throws Exception {
            // 초당 10건을 넘는 지속 요청은 버스트를 다 쓴 뒤 막힌다(AC 1, AC 검증 갭)
            List<Integer> statuses = pacedAfterBurst("198.51.100.13", 60, "0.05");

            assertThat(statuses).contains(429);
        }

        @Test
        @DisplayName("should answer 429 to some of 60 category requests when one IP sends them at once")
        void capsBurstForLiveCategories() throws Exception {
            // 캐시 location(/api/broadcasts/categories)은 /api/의 제한을 물려받지 않는다(#165)
            List<Integer> statuses = burst(edgeClient, "198.51.100.165", "/api/broadcasts/categories", 60);

            assertThat(statuses).hasSize(60).contains(200, 429);
        }

        @Test
        @DisplayName("should answer at most 45 of 60 requests for a cached channel with 200 when one IP sends them at once")
        void capsBurstForCachedChannel() throws Exception {
            // 캐시 location(/api/channels/{id})도 같은 버스트 상한을 갖는다(AC 1, 2차 AC 검증 갭)
            List<Integer> statuses = burst(edgeClient, "198.51.100.15", "/api/channels/21", 60);

            assertThat(statuses.stream().filter(status -> status == 200).count()).isLessThanOrEqualTo(45);
        }

        @Test
        @DisplayName("should answer every request for a cached channel with 200 when one IP sends 40 requests at once")
        void allowsBurstOfFortyForCachedChannel() throws Exception {
            // 시청자가 가장 많이 묻는 캐시 경로에서도 페이지를 열 때 몰리는 40건은 막지 않는다(AC 2, 2차 AC 검증 갭)
            List<Integer> statuses = burst(edgeClient, "198.51.100.16", "/api/channels/21", 40);

            assertThat(statuses).hasSize(40).containsOnly(200);
        }

        @Test
        @DisplayName("should reject requests with 429 when one IP that used its burst keeps sending 13 requests per second for 3 seconds")
        void limitsSlightlyFasterRateAfterBurst() throws Exception {
            // 초당 10건을 조금 넘는 지속 요청도 막힌다. 시간 편차는 실제로 보내는 속도를 늦출 뿐이라 원래 설정에서는 429가 더 늦게 날 뿐이다
            List<Integer> statuses = pacedAfterBurst("198.51.100.17", 39, "0.077");

            assertThat(statuses).contains(429);
        }

        @Test
        @DisplayName("should answer every request with 200 when one IP sends 40 requests at once")
        void allowsBurstOfForty() throws Exception {
            List<Integer> statuses = burst(edgeClient, "198.51.100.5", "/api/channels/0021", 40);

            assertThat(statuses).hasSize(40).containsOnly(200);
        }

        @Test
        @DisplayName("should reject requests for a cached channel with 429 when one IP goes over the limit")
        void limitsCachedChannel() throws Exception {
            List<Integer> statuses = burst(edgeClient, "198.51.100.6", "/api/channels/21", 60);

            assertThat(statuses).contains(429);
        }

        @Test
        @DisplayName("should answer 429 when one IP sends 60 requests at once to the public API")
        void rejectsOverLimit() throws Exception {
            List<Integer> statuses = burst(edgeClient, "198.51.100.7", "/api/channels/0021", 60);

            assertThat(statuses).contains(429);
        }

        @Test
        @DisplayName("should not pass rejected requests to Spring when one IP goes over the limit")
        void keepsRejectedFromSpring() throws Exception {
            List<Integer> statuses = burst(edgeClient, "198.51.100.8", "/api/channels/0021", 60);
            long answered = statuses.stream().filter(status -> status == 200).count();

            // Spring까지 간 것은 200으로 답한 것뿐이고, 그래서 60건 전부는 아니다
            assertThat(springCalls("198.51.100.8")).isEqualTo(answered).isLessThan(60);
        }

        @Test
        @DisplayName("should answer the rate limit 429 with a JSON body whose code is RATE_LIMITED")
        void answersRateLimitedBody() throws Exception {
            String body = bodyAfterBurst(edgeClient, "198.51.100.9", "/api/channels/0021", 60);

            assertThat(body).contains("\"code\":\"RATE_LIMITED\"");
        }

        @Test
        @DisplayName("should keep answering another IP with 200 when one IP goes over the limit")
        void keepsOtherIpsAnswered() throws Exception {
            // outside 망의 클라이언트(자기 주소로 센다)가 한도를 넘겨 계속 보내는 동안 다른 IP가 보낸다.
            // 다 보낸 뒤에 보내면 그 사이에 토큰이 다시 차 두 IP를 함께 세도 통과한다
            ExecutorService pool = Executors.newSingleThreadExecutor();
            try {
                // 429는 금방 나와 건수로 보내면 다른 IP가 보내기 전에 끝난다. 3초 동안 계속 보낸다
                String url = ENTRY + "/api/channels/0021";
                String flooding = "end=$(($(date +%s) + 3)); while [ $(date +%s) -lt $end ]; do "
                        + "curl -s -o /dev/null " + url + " -o /dev/null " + url + " -o /dev/null " + url + "; done";
                Future<ExecResult> flood = pool.submit(() -> outsideClient.execInContainer("sh", "-c", flooding));
                Thread.sleep(1000);

                List<Integer> statuses = burst(edgeClient, "198.51.100.10", "/api/channels/0021", 1);
                flood.get();

                assertThat(statuses).containsOnly(200);
            } finally {
                pool.shutdown();
            }
        }

        @Test
        @DisplayName("should ignore X-Forwarded-For sent from outside the edge range")
        void ignoresForwardedForFromOutside() throws Exception {
            // edge가 아닌 곳에서 요청마다 다른 X-Forwarded-For를 붙여도 한 IP로 센다
            List<String> spoofed = new ArrayList<>();
            for (int i = 0; i < 60; i++) {
                spoofed.add("203.0.113." + (i + 1));
            }

            List<Integer> statuses = sendAll(outsideClient, "GET", "/api/channels/0021", spoofed);

            assertThat(statuses).contains(429);
        }

        @Test
        @DisplayName("should pass the login block 429 from Spring through unchanged")
        void passesSpringLoginBlock() throws Exception {
            String body = body(edgeClient, "POST", "198.51.100.11", "/api/auth/login");

            assertThat(body).contains("\"code\":\"MEMBER_LOGIN_BLOCKED\"");
        }
    }
}
