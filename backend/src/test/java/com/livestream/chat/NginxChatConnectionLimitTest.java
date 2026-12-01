package com.livestream.chat;

import static org.assertj.core.api.Assertions.assertThat;

import jakarta.websocket.server.ServerContainer;
import jakarta.websocket.server.ServerEndpointConfig;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.WebSocket;
import java.net.http.WebSocketHandshakeException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import org.apache.catalina.servlets.DefaultServlet;
import org.apache.catalina.startup.Tomcat;
import org.apache.tomcat.websocket.server.WsSci;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.http.HttpHeaders;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;
import org.springframework.web.socket.adapter.standard.StandardWebSocketHandlerAdapter;
import org.springframework.web.socket.adapter.standard.StandardWebSocketSession;
import org.springframework.web.socket.handler.TextWebSocketHandler;
import org.testcontainers.Testcontainers;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.Network;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.images.builder.Transferable;

class NginxChatConnectionLimitTest {

    private static final String NGINX_IMAGE = "nginx:1.30.7-alpine";
    private static final HttpClient CLIENT = HttpClient.newHttpClient();

    @TempDir
    static Path tempDir;

    private static Network edgeNetwork;
    private static Tomcat firstSpring;
    private static Tomcat secondSpring;
    private static GenericContainer<?> nginx;
    private static GenericContainer<?> edge;
    private static URI endpoint;

    private final ConcurrentLinkedQueue<WebSocket> opened = new ConcurrentLinkedQueue<>();

    @BeforeAll
    static void startProxies() throws Exception {
        firstSpring = startSpringWebSocket("api-1");
        secondSpring = startSpringWebSocket("api-2");
        int firstPort = firstSpring.getConnector().getLocalPort();
        int secondPort = secondSpring.getConnector().getLocalPort();
        Testcontainers.exposeHostPorts(firstPort, secondPort);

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

        // Testcontainers forwards the two host ports to the two local Spring WebSocket adapters.
        var lookup = nginx.execInContainer("getent", "hosts", "host.testcontainers.internal");
        assertThat(lookup.getExitCode()).as("forwarded host address: %s", lookup.getStderr()).isZero();
        String hostAddress = lookup.getStdout().strip().split("\\s+")[0];
        String config = Files.readString(Path.of("..", "infra", "nginx", "nginx.conf"))
                .replace("api-1:8080 resolve", hostAddress + ":" + firstPort)
                .replace("api-2:8080 resolve", hostAddress + ":" + secondPort);
        nginx.copyFileToContainer(Transferable.of(config), "/etc/nginx/conf.d/default.conf");
        var started = nginx.execInContainer("nginx");
        assertThat(started.getExitCode()).as("project nginx: %s", started.getStderr()).isZero();

        // The test client is outside Docker. This proxy originates requests from the trusted edge network.
        edge = new GenericContainer<>(NGINX_IMAGE)
                .withNetwork(edgeNetwork)
                .withExposedPorts(80)
                .withCopyToContainer(Transferable.of("""
                        server {
                            listen 80;
                            location / {
                                proxy_pass http://entry;
                                proxy_http_version 1.1;
                                proxy_set_header Upgrade $http_upgrade;
                                proxy_set_header Connection upgrade;
                                proxy_set_header X-Forwarded-For $http_x_forwarded_for;
                            }
                        }
                        """), "/etc/nginx/conf.d/default.conf")
                .waitingFor(Wait.forListeningPort());
        edge.start();
        endpoint = URI.create("ws://" + edge.getHost() + ":" + edge.getMappedPort(80) + "/ws/chat?channelId=7");
    }

    private static Tomcat startSpringWebSocket(String instance) throws Exception {
        var handler = new TextWebSocketHandler() {
            @Override
            protected void handleTextMessage(WebSocketSession session, TextMessage message) throws Exception {
                session.sendMessage(new TextMessage(instance + ":" + message.getPayload()));
            }
        };
        Path directory = Files.createDirectory(tempDir.resolve(instance));
        var tomcat = new Tomcat();
        tomcat.setBaseDir(directory.toString());
        tomcat.setPort(0);
        tomcat.getConnector();
        var context = tomcat.addContext("", directory.toString());
        Tomcat.addServlet(context, "default", new DefaultServlet());
        context.addServletMappingDecoded("/", "default");
        context.addServletContainerInitializer((classes, servletContext) -> {
            new WsSci().onStartup(Set.of(), servletContext);
            var container = (ServerContainer) servletContext.getAttribute(ServerContainer.class.getName());
            var configuration = ServerEndpointConfig.Builder.create(StandardWebSocketHandlerAdapter.class, "/ws/chat")
                    .configurator(new ServerEndpointConfig.Configurator() {
                        @Override
                        public <T> T getEndpointInstance(Class<T> endpointClass) {
                            var session = new StandardWebSocketSession(new HttpHeaders(), Map.of(), null, null);
                            return endpointClass.cast(new StandardWebSocketHandlerAdapter(handler, session));
                        }
                    }).build();
            try {
                container.addEndpoint(configuration);
            } catch (jakarta.websocket.DeploymentException e) {
                throw new jakarta.servlet.ServletException(e);
            }
        }, Set.of());
        tomcat.start();
        return tomcat;
    }

    @AfterEach
    void closeSockets() {
        opened.forEach(WebSocket::abort);
    }

    @AfterAll
    static void stopProxies() throws Exception {
        if (edge != null) edge.stop();
        if (nginx != null) nginx.stop();
        if (edgeNetwork != null) edgeNetwork.close();
        stopSpringWebSocket(secondSpring);
        stopSpringWebSocket(firstSpring);
    }

    private static void stopSpringWebSocket(Tomcat tomcat) throws Exception {
        if (tomcat != null) {
            tomcat.stop();
            tomcat.destroy();
        }
    }

    private CompletableFuture<Handshake> open(String ip) {
        var probe = new Probe();
        return CLIENT.newWebSocketBuilder().connectTimeout(Duration.ofSeconds(5))
                .header("X-Forwarded-For", ip)
                .buildAsync(endpoint, probe)
                .handle((socket, failure) -> {
                    if (failure == null) {
                        opened.add(socket);
                        probe.socket = socket;
                        return new Handshake(101, probe);
                    }
                    Throwable cause = failure instanceof CompletionException ? failure.getCause() : failure;
                    if (cause instanceof WebSocketHandshakeException handshakeError) {
                        return new Handshake(handshakeError.getResponse().statusCode(), null);
                    }
                    throw new CompletionException(cause);
                });
    }

    private List<Probe> open(String ip, int count) throws Exception {
        var probes = new ArrayList<Probe>();
        for (int index = 0; index < count; index++) {
            Handshake handshake = open(ip).get(7, TimeUnit.SECONDS);
            assertThat(handshake.status()).as("connection %s for %s", index + 1, ip).isEqualTo(101);
            probes.add(handshake.probe());
        }
        return probes;
    }

    private record Handshake(int status, Probe probe) {
    }

    private static final class Probe implements WebSocket.Listener {
        private final BlockingQueue<String> replies = new LinkedBlockingQueue<>();
        private final StringBuilder text = new StringBuilder();
        private final CompletableFuture<Integer> closed = new CompletableFuture<>();
        private WebSocket socket;

        @Override
        public CompletionStage<?> onText(WebSocket ws, CharSequence data, boolean last) {
            text.append(data);
            if (last) {
                replies.add(text.toString());
                text.setLength(0);
            }
            ws.request(1);
            return null;
        }

        @Override
        public CompletionStage<?> onClose(WebSocket ws, int status, String reason) {
            closed.complete(status);
            return null;
        }

        String echo(String message) throws Exception {
            socket.sendText(message, true).get(3, TimeUnit.SECONDS);
            String reply = replies.poll(3, TimeUnit.SECONDS);
            assertThat(reply).as("WebSocket reply for %s", message).endsWith(":" + message);
            return reply.substring(0, reply.indexOf(':'));
        }

        void close() throws Exception {
            socket.sendClose(WebSocket.NORMAL_CLOSURE, "done").get(3, TimeUnit.SECONDS);
            assertThat(closed.get(3, TimeUnit.SECONDS)).isEqualTo(WebSocket.NORMAL_CLOSURE);
        }
    }

    @Nested
    @DisplayName("nginx /ws")
    class Connections {

        @Test
        @DisplayName("should return 429 for the eleventh connection and keep all ten receiving across both Spring instances")
        void limitsAcrossUpstreams() throws Exception {
            String ip = "198.51.100.20";
            List<Probe> probes = open(ip, 10);
            var before = new ArrayList<String>();
            for (Probe probe : probes) before.add(probe.echo("before"));
            assertThat(before).contains("api-1", "api-2");

            assertThat(open(ip).get(7, TimeUnit.SECONDS).status()).isEqualTo(429);

            for (int index = 0; index < probes.size(); index++) {
                assertThat(probes.get(index).echo("after-" + index)).isEqualTo(before.get(index));
            }
        }

        @Test
        @DisplayName("should accept a connection from a different client IP while the first IP is at its limit")
        void countsForwardedIpsSeparately() throws Exception {
            String fullIp = "198.51.100.30";
            open(fullIp, 10);
            CompletableFuture<Handshake> rejected = open(fullIp);
            Probe other = open("198.51.100.31", 1).getFirst();
            assertThat(other.echo("other client")).isIn("api-1", "api-2");
            assertThat(rejected.get(7, TimeUnit.SECONDS).status()).isEqualTo(429);
        }

        @Test
        @DisplayName("should accept a replacement connection after one of the ten connections closes")
        void freesSlotOnClose() throws Exception {
            String ip = "198.51.100.40";
            List<Probe> probes = open(ip, 10);
            Handshake beforeClose = open(ip).get(7, TimeUnit.SECONDS);
            probes.getFirst().close();
            assertThat(open(ip, 1).getFirst().echo("replacement")).isIn("api-1", "api-2");
            assertThat(beforeClose.status()).isEqualTo(429);
        }

        @Test
        @DisplayName("should accept only one of two concurrent handshakes when the same IP has nine open connections")
        void keepsLastSlotAtomic() throws Exception {
            String ip = "198.51.100.50";
            open(ip, 9);

            CompletableFuture<Handshake> first = open(ip);
            CompletableFuture<Handshake> second = open(ip);

            assertThat(List.of(first.get(7, TimeUnit.SECONDS).status(), second.get(7, TimeUnit.SECONDS).status()))
                    .containsExactlyInAnyOrder(101, 429);
        }
    }
}
