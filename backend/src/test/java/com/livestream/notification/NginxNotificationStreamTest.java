package com.livestream.notification;

import static org.assertj.core.api.Assertions.assertThat;

import com.livestream.LiveStreamingApplication;
import com.livestream.TestcontainersConfiguration;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.WebSocket;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.testcontainers.Testcontainers;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.Network;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.images.builder.Transferable;
import org.testcontainers.oracle.OracleContainer;

// 프로젝트의 nginx.conf 뒤에 실제 앱을 두고 오래 열린 연결과 IP당 연결 수를 본다
@SpringBootTest
@Import(TestcontainersConfiguration.class)
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class NginxNotificationStreamTest {

    private static final String NGINX_IMAGE = "nginx:1.30.7-alpine";
    private static final String STREAM = "/api/me/notifications/stream";

    // app.scheduling.enabled를 켜면 결제 대조까지 돌아 실제 결제사를 부른다. 25초 신호만 돌게 한다
    @Configuration(proxyBeanMethods = false)
    @EnableScheduling
    static class SchedulingOn {
    }

    @Autowired OracleContainer oracle;
    @Autowired @Qualifier("redisContainer") GenericContainer<?> redis;

    private ConfigurableApplicationContext app;
    private StreamTestData data;
    private Network edgeNetwork;
    private GenericContainer<?> nginx;
    private GenericContainer<?> edge;
    private String entry;

    @BeforeAll
    void start() throws Exception {
        app = new SpringApplicationBuilder(LiveStreamingApplication.class, SchedulingOn.class).run("--server.port=0",
                "--spring.datasource.url=" + oracle.getJdbcUrl(),
                "--spring.datasource.username=" + oracle.getUsername(),
                "--spring.datasource.password=" + oracle.getPassword(),
                "--spring.data.redis.host=" + redis.getHost(),
                "--spring.data.redis.port=" + redis.getMappedPort(6379),
                "--app.operator.email=", "--app.operator.password=");
        data = new StreamTestData(app);
        int port = app.getEnvironment().getRequiredProperty("local.server.port", Integer.class);
        Testcontainers.exposeHostPorts(port);

        edgeNetwork = Network.builder()
                .createNetworkCmdModifier(cmd -> cmd.withIpam(new com.github.dockerjava.api.model.Network.Ipam()
                        .withConfig(new com.github.dockerjava.api.model.Network.Ipam.Config().withSubnet("10.250.0.0/24"))))
                .build();
        nginx = new GenericContainer<>(NGINX_IMAGE)
                .withNetwork(edgeNetwork)
                .withNetworkAliases("entry", "mediamtx")
                .withAccessToHost(true)
                .withCommand("sleep", "infinity")
                .waitingFor(Wait.forSuccessfulCommand("true"));
        nginx.start();
        String host = nginx.execInContainer("getent", "hosts", "host.testcontainers.internal")
                .getStdout().strip().split("\\s+")[0];
        nginx.copyFileToContainer(Transferable.of(Files.readString(Path.of("..", "infra", "nginx", "nginx.conf"))
                .replace("api-1:8080 resolve", host + ":" + port)
                .replace("api-2:8080 resolve", host + ":" + port)), "/etc/nginx/conf.d/default.conf");
        var started = nginx.execInContainer("nginx");
        assertThat(started.getExitCode()).as("project nginx: %s", started.getStderr()).isZero();

        // 시험하는 쪽은 도커 밖이다. 믿는 edge 대역에서 온 요청으로 만들어 IP를 정한다
        edge = new GenericContainer<>(NGINX_IMAGE)
                .withNetwork(edgeNetwork)
                .withExposedPorts(80)
                .withCopyToContainer(Transferable.of("""
                        server {
                            listen 80;
                            location / {
                                proxy_pass http://entry;
                                proxy_http_version 1.1;
                                proxy_buffering off;
                                proxy_read_timeout 300s;
                                proxy_set_header Host $host;
                                proxy_set_header Upgrade $http_upgrade;
                                proxy_set_header Connection $http_connection;
                                proxy_set_header X-Forwarded-For $http_x_forwarded_for;
                            }
                        }
                        """), "/etc/nginx/conf.d/default.conf")
                .waitingFor(Wait.forListeningPort());
        edge.start();
        entry = edge.getHost() + ":" + edge.getMappedPort(80);
    }

    @AfterAll
    void stop() {
        if (edge != null) edge.stop();
        if (nginx != null) nginx.stop();
        if (edgeNetwork != null) edgeNetwork.close();
        if (app != null) app.close();
    }

    @Nested
    @DisplayName("nginx.conf")
    class NginxConf {

        @Test
        @Tag("slow-notification-stream")
        @DisplayName("should keep the stream open for 70 quiet seconds and pass the next notification at once when the connection goes through nginx")
        void quietConnection() throws Exception {
            var login = data.login(data.follower());
            try (var client = SseClient.open("http://" + entry + STREAM, login.cookie(), "X-Forwarded-For", "198.51.100.60")) {
                assertThat(client.response.statusCode()).isEqualTo(200);
                assertThat(client.next("event:", Duration.ofSeconds(70))).isNull();
                assertThat(client.ended).isNotDone();

                app.getBean(NotificationPublisher.class).publish(data.notified());

                assertThat(client.next("event:", Duration.ofSeconds(2))).isEqualTo("event:notification");
            }
        }

        @Test
        @DisplayName("should accept ten streams and reject the eleventh with a 429 JSON body while the same address still opens ten chat connections")
        void limitsPerAddress() throws Exception {
            String ip = "198.51.100.70";
            var login = data.login(data.follower());
            var streams = new ArrayList<SseClient>();
            var chats = new ArrayList<WebSocket>();
            try {
                for (int i = 1; i <= 10; i++) {
                    var stream = SseClient.open("http://" + entry + STREAM, login.cookie(), "X-Forwarded-For", ip);
                    streams.add(stream);
                    assertThat(stream.response.statusCode()).as("stream %s", i).isEqualTo(200);
                }

                var rejected = SseClient.open("http://" + entry + STREAM, login.cookie(), "X-Forwarded-For", ip);
                streams.add(rejected);
                assertThat(rejected.response.statusCode()).isEqualTo(429);
                assertThat(rejected.next("{", Duration.ofSeconds(2))).contains("\"code\":\"RATE_LIMITED\"");

                for (int i = 1; i <= 10; i++) {
                    chats.add(HttpClient.newHttpClient().newWebSocketBuilder()
                            .header("X-Forwarded-For", ip).header("Origin", "http://localhost:8000")
                            .buildAsync(URI.create("ws://" + entry + "/ws/chat?channelId=" + data.channel),
                                    new WebSocket.Listener() { })
                            .get(7, TimeUnit.SECONDS));
                }
                assertThat(chats).hasSize(10).noneMatch(WebSocket::isInputClosed);
            } finally {
                for (SseClient stream : streams) stream.close();
                chats.forEach(WebSocket::abort);
            }
        }
    }

    @Nested
    class Heartbeat {

        @Test
        @DisplayName("should send the first empty signal by itself within 25 seconds when the connection is quiet")
        void sendsSignal() throws Exception {
            int port = app.getEnvironment().getRequiredProperty("local.server.port", Integer.class);
            var login = data.login(data.follower());
            try (var client = SseClient.open("http://localhost:" + port + STREAM, login.cookie())) {
                assertThat(client.response.statusCode()).isEqualTo(200);
                // 1초는 전달 여유
                assertThat(client.next(":", Duration.ofSeconds(26))).isNotNull();
            }
        }
    }
}
