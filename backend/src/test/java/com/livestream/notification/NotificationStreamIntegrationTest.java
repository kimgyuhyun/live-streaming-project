package com.livestream.notification;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

import com.livestream.LiveStreamingApplication;
import com.livestream.TestcontainersConfiguration;
import com.livestream.member.LoginMember;
import com.livestream.member.Role;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.context.annotation.Import;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.MockMvc;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.oracle.OracleContainer;
import org.testcontainers.utility.DockerImageName;

// 실제 포트로 띄운 앱에 HTTP로 붙는다. 서버 두 대, 연결 시간 만료, 종료, Redis 재시작은 MockMvc로 볼 수 없다
@SpringBootTest
@AutoConfigureMockMvc
@Import(TestcontainersConfiguration.class)
@ExtendWith(OutputCaptureExtension.class)
class NotificationStreamIntegrationTest {

    private static final String STREAM = "/api/me/notifications/stream";
    private static final Duration SOON = Duration.ofSeconds(5);

    @Autowired OracleContainer oracle;
    @Autowired @Qualifier("redisContainer") GenericContainer<?> redis;
    @Autowired MockMvc mvc;

    private final List<ConfigurableApplicationContext> servers = new ArrayList<>();
    private final List<SseClient> clients = new ArrayList<>();

    @AfterEach
    void close() throws Exception {
        for (SseClient client : clients) client.close();
        servers.forEach(ConfigurableApplicationContext::close);
    }

    private ConfigurableApplicationContext server(String... extra) {
        return server(redis.getHost(), redis.getMappedPort(6379), extra);
    }

    private ConfigurableApplicationContext server(String redisHost, int redisPort, String... extra) {
        var arguments = new ArrayList<>(List.of("--server.port=0",
                "--spring.datasource.url=" + oracle.getJdbcUrl(),
                "--spring.datasource.username=" + oracle.getUsername(),
                "--spring.datasource.password=" + oracle.getPassword(),
                "--spring.data.redis.host=" + redisHost,
                "--spring.data.redis.port=" + redisPort,
                "--app.operator.email=", "--app.operator.password="));
        arguments.addAll(List.of(extra));
        var server = new SpringApplicationBuilder(LiveStreamingApplication.class).run(arguments.toArray(String[]::new));
        servers.add(server);
        return server;
    }

    private static int port(ConfigurableApplicationContext server) {
        return server.getEnvironment().getRequiredProperty("local.server.port", Integer.class);
    }

    private SseClient connect(ConfigurableApplicationContext server, StreamTestData.Login login) throws Exception {
        var client = SseClient.open("http://localhost:" + port(server) + STREAM, login.cookie());
        clients.add(client);
        assertThat(client.response.statusCode()).isEqualTo(200);
        return client;
    }

    private static void publish(ConfigurableApplicationContext server, long broadcastId) {
        server.getBean(NotificationPublisher.class).publish(broadcastId);
    }

    @Nested
    class Deliver {

        @Test
        @DisplayName("should deliver the channel name and title to two followers on different servers but not to a member who does not follow when one server creates the notification")
        void acrossServers() throws Exception {
            var first = server();
            var second = server();
            var data = new StreamTestData(first);
            var onFirst = connect(first, data.login(data.follower()));
            var onSecond = connect(second, data.login(data.follower()));
            var stranger = connect(second, data.login(data.member()));
            long id = data.broadcast();

            // 만드는 작업이 저장하고 알린다
            new NotificationScheduler(first.getBean(NotificationMapper.class), data.service,
                    first.getBean(NotificationPublisher.class)).run();

            for (SseClient follower : List.of(onFirst, onSecond)) {
                assertThat(follower.next("event:", SOON)).isEqualTo("event:notification");
                assertThat(follower.next("data:", SOON)).contains("\"broadcastId\":" + id,
                        "\"channelId\":" + data.channel, "\"channelName\":\"하늘\"", "\"title\":\"첫 방송\"",
                        "\"startedAt\":\"20");
            }
            // 팔로워 둘 다 받은 뒤에도 오지 않는다
            assertThat(stranger.next("event:", Duration.ofSeconds(1))).isNull();
        }

        @Test
        @DisplayName("should keep receiving on the open connection and on a new one when Redis stops and starts again")
        void survivesRedisRestart() throws Exception {
            int redisPort;
            try (var free = new ServerSocket(0)) {
                redisPort = free.getLocalPort();
            }
            // 껐다 켜도 같은 포트여야 앱이 다시 붙는다
            try (var ownRedis = new GenericContainer<>(DockerImageName.parse("redis:8.8.4-alpine")).withExposedPorts(6379)) {
                ownRedis.setPortBindings(List.of(redisPort + ":6379"));
                ownRedis.start();
                var server = server(ownRedis.getHost(), redisPort);
                try {
                    var data = new StreamTestData(server);
                    long follower = data.follower();
                    var open = connect(server, data.login(follower));
                    publish(server, data.notified());
                    assertThat(open.next("event:", SOON)).isEqualTo("event:notification");

                    ownRedis.getDockerClient().stopContainerCmd(ownRedis.getContainerId()).exec();
                    long missed = data.notified();
                    publish(server, missed);
                    ownRedis.getDockerClient().startContainerCmd(ownRedis.getContainerId()).exec();

                    long after = data.notified();
                    await().atMost(Duration.ofSeconds(60)).pollInterval(Duration.ofSeconds(1)).until(() -> {
                        publish(server, after);
                        String received = open.next("data:", Duration.ofMillis(500));
                        return received != null && received.contains("\"broadcastId\":" + after + ",");
                    });
                    var reopened = connect(server, data.login(follower));
                    publish(server, data.notified());
                    assertThat(reopened.next("event:", SOON)).isEqualTo("event:notification");
                } finally {
                    server.close();
                }
            }
        }
    }

    @Nested
    class Close {

        @Test
        @DisplayName("should limit a connection to 30 minutes when no other limit is configured")
        void thirtyMinutes() throws Exception {
            var login = new UsernamePasswordAuthenticationToken(new LoginMember(1, Role.MEMBER), null, List.of());

            var result = mvc.perform(get(STREAM).with(authentication(login))).andReturn();

            assertThat(result.getRequest().isAsyncStarted()).isTrue();
            assertThat(result.getRequest().getAsyncContext().getTimeout()).isEqualTo(1_800_000);
        }

        @Test
        @DisplayName("should close the connection without warning or error logs when the time limit passes for a member who is still signed in")
        void expiresSignedIn(CapturedOutput output) throws Exception {
            var server = server("--app.notification.stream-timeout=2s");
            var data = new StreamTestData(server);
            var login = data.login(data.follower());
            int before = output.getAll().length();

            var client = connect(server, login);
            client.ended.get(6, TimeUnit.SECONDS);

            assertQuiet(output.getAll().substring(before));
            // 다시 붙을 수 있다
            connect(server, login);
        }

        @Test
        @DisplayName("should close the connection without warning or error logs when the time limit passes after the member signed out")
        void expiresSignedOut(CapturedOutput output) throws Exception {
            var server = server("--app.notification.stream-timeout=2s");
            var data = new StreamTestData(server);
            var login = data.login(data.follower());
            int before = output.getAll().length();

            var client = connect(server, login);
            data.logout(login);
            client.ended.get(6, TimeUnit.SECONDS);

            assertQuiet(output.getAll().substring(before));
            try (var rejected = SseClient.open("http://localhost:" + port(server) + STREAM, login.cookie())) {
                assertThat(rejected.response.statusCode()).isEqualTo(401);
            }
        }

        @Test
        @DisplayName("should leave no warning or error logs when the next signal finds that the browser has already left")
        void browserLeft(CapturedOutput output) throws Exception {
            var server = server();
            var data = new StreamTestData(server);
            var streams = server.getBean(NotificationStreams.class);
            var client = connect(server, data.login(data.follower()));
            assertThat(openMembers(streams)).hasSize(1);
            int before = output.getAll().length();

            client.close();
            // 상대가 떠난 것은 몇 번 써 봐야 드러난다
            await().atMost(SOON).pollInterval(Duration.ofMillis(200)).until(() -> {
                streams.heartbeat();
                return openMembers(streams).isEmpty();
            });
            // 남은 뒷처리까지 끝난 뒤에 본다. 종료는 진행 중인 요청을 기다린다
            server.close();

            assertQuiet(output.getAll().substring(before));
        }

        private static Map<?, ?> openMembers(NotificationStreams streams) {
            return (Map<?, ?>) ReflectionTestUtils.getField(streams, "connectionsByMember");
        }

        private static void assertQuiet(String log) {
            assertThat(log.lines()).noneMatch(line -> line.contains(" WARN ") || line.contains(" ERROR "));
        }

        @Test
        @DisplayName("should reject the stream with 401 when unauthenticated")
        void unauthenticated() throws Exception {
            var response = mvc.perform(get(STREAM)).andReturn().getResponse();

            assertThat(response.getStatus()).isEqualTo(401);
            assertThat(response.getContentAsString(StandardCharsets.UTF_8)).contains("\"code\":\"UNAUTHENTICATED\"");
        }
    }

    @Nested
    class Stop {

        @Test
        @DisplayName("should close open connections and finish shutting down within five seconds when the server stops")
        void closesOpenConnections() throws Exception {
            var server = server();
            var data = new StreamTestData(server);
            var client = connect(server, data.login(data.follower()));

            long start = System.nanoTime();
            server.close();
            long elapsed = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start);

            client.ended.get(1, TimeUnit.SECONDS);
            assertThat(elapsed).isLessThan(5_000);
        }

        @Test
        @DisplayName("should finish shutting down within the five second budget when a real client stopped reading")
        void stuckClient() throws Exception {
            var server = server();
            var data = new StreamTestData(server);
            var login = data.login(data.follower());
            var healthy = connect(server, data.login(data.follower()));
            long id = data.notified();
            try (var stuck = new Socket()) {
                stuck.setReceiveBufferSize(4096);
                stuck.connect(new InetSocketAddress("localhost", port(server)));
                stuck.getOutputStream().write(("GET " + STREAM + " HTTP/1.1\r\nHost: localhost\r\nCookie: "
                        + login.cookie() + "\r\n\r\n").getBytes(StandardCharsets.UTF_8));
                assertThat(new String(stuck.getInputStream().readNBytes(12), StandardCharsets.UTF_8))
                        .isEqualTo("HTTP/1.1 200");
                // 소켓 버퍼에 다 들어가지 않을 만큼 커야 전송이 막힌다
                server.getBean(StringRedisTemplate.class).convertAndSend("notification:new",
                        "{\"broadcastId\":" + id + ",\"title\":\"" + "x".repeat(12_000_000) + "\"}");
                assertThat(healthy.next("data:", Duration.ofSeconds(10))).hasSizeGreaterThan(12_000_000);

                long start = System.nanoTime();
                server.close();
                long elapsed = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start);

                // 알림 연결에 5초, 나머지는 앱이 원래 내려가는 데 드는 시간
                assertThat(elapsed).isLessThan(7_000);
            }
        }
    }
}
