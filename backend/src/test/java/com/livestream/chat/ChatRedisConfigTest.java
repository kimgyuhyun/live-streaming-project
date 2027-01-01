package com.livestream.chat;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.when;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Duration;
import java.util.Map;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.Callable;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.config.BeanPostProcessor;
import org.springframework.context.SmartLifecycle;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.data.redis.connection.RedisConnectionFactory;
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.listener.RedisMessageListenerContainer;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.utility.DockerImageName;

@Testcontainers
class ChatRedisConfigTest {

    @Container
    private static final GenericContainer<?> REDIS = new GenericContainer<>(DockerImageName.parse("redis:8.8.4-alpine"))
            .withExposedPorts(6379);

    // 다음에 여는 Redis 연결 하나를 멈춘다. 컨테이너는 구독할 채널 목록을 뜬 뒤 연결을 연다
    private final AtomicReference<Gate> nextConnection = new AtomicReference<>();
    // 이 스레드가 구독이나 해지의 완료를 기다리기 직전에 멈춘다
    private final ThreadLocal<Gate> beforeWaiting = new ThreadLocal<>();

    private final EarliestBean earliest = new EarliestBean();
    private AnnotationConfigApplicationContext context;
    private ChatWebSocketHandler handler;
    private StringRedisTemplate redis;

    @BeforeEach
    void startServer() {
        context = new AnnotationConfigApplicationContext();
        context.register(ChatRedisConfig.class);
        context.registerBean(RedisConnectionFactory.class, this::connectionFactory);
        context.getBeanFactory().addBeanPostProcessor(new BeanPostProcessor() {
            @Override
            public Object postProcessBeforeInitialization(Object bean, String beanName) {
                return bean instanceof RedisMessageListenerContainer container ? pausable(container) : bean;
            }
        });
        context.registerBean(EarliestBean.class, () -> earliest);
        context.refresh();
        handler = new ChatWebSocketHandler(mock(ChatService.class),
                context.getBean(RedisMessageListenerContainer.class), new ObjectMapper());
        redis = new StringRedisTemplate(context.getBean(RedisConnectionFactory.class));
    }

    @AfterEach
    void stopServer() {
        context.close();
    }

    @Nested
    @DisplayName("chatRedisMessageListenerContainer")
    class ListenerContainer {

        @Test
        @DisplayName("should already be listening when the first lifecycle bean of the server starts")
        void listensBeforeLifecycleStarts() {
            assertThat(earliest.listeningAtStart).isTrue();
        }

        @Test
        @DisplayName("should deliver to both rooms when their first viewers join at the same time")
        void overlappingFirstJoins() throws Exception {
            var connecting = new Gate();
            nextConnection.set(connecting);
            var first = viewer(1);
            var second = viewer(2);

            var firstJoin = run(() -> handler.afterConnectionEstablished(first.session()), null);
            awaitUntil(() -> connecting.isReached() || firstJoin.isDone());
            var secondJoin = run(() -> handler.afterConnectionEstablished(second.session()), null);
            // 둘째는 첫째의 구독이 끝나기를 기다리거나, 기다릴 것이 없으면 그대로 끝난다
            awaitUntil(() -> secondJoin.isDone() || secondJoin.thread().getState() == Thread.State.TIMED_WAITING);
            connecting.open();
            firstJoin.finish();
            secondJoin.finish();

            redis.convertAndSend("chat:1", "첫째 방");
            redis.convertAndSend("chat:2", "둘째 방");
            assertThat(first.next()).isEqualTo("첫째 방");
            assertThat(second.next()).isEqualTo("둘째 방");
        }

        @Test
        @DisplayName("should deliver to a room when its first viewer joins while the last viewer of another room is leaving")
        void joinsDuringLastLeave() throws Exception {
            var last = viewer(1);
            handler.afterConnectionEstablished(last.session());
            var leaving = new Gate();
            var next = viewer(2);

            var leave = run(() -> handler.afterConnectionClosed(last.session(), CloseStatus.NORMAL), leaving);
            awaitUntil(() -> leaving.isReached() || leave.isDone());
            run(() -> handler.afterConnectionEstablished(next.session()), null).finish();
            leaving.open();
            leave.finish();

            redis.convertAndSend("chat:2", "둘째 방");
            assertThat(next.next()).isEqualTo("둘째 방");
        }

        @Test
        @DisplayName("should finish joining and deliver when the last viewer of another room finishes leaving during the join")
        void lastLeaveEndsDuringJoin() throws Exception {
            var last = viewer(1);
            handler.afterConnectionEstablished(last.session());
            var leaving = new Gate();
            var joining = new Gate();
            var next = viewer(2);

            var leave = run(() -> handler.afterConnectionClosed(last.session(), CloseStatus.NORMAL), leaving);
            awaitUntil(() -> leaving.isReached() || leave.isDone());
            var join = run(() -> handler.afterConnectionEstablished(next.session()), joining);
            awaitUntil(() -> joining.isReached() || join.isDone());
            leaving.open();
            leave.finish();
            joining.open();
            join.finish();

            redis.convertAndSend("chat:2", "둘째 방");
            assertThat(next.next()).isEqualTo("둘째 방");
        }
    }

    private RedisConnectionFactory connectionFactory() {
        var factory = spy(new LettuceConnectionFactory(REDIS.getHost(), REDIS.getMappedPort(6379)));
        doAnswer(invocation -> {
            Gate gate = nextConnection.getAndSet(null);
            if (gate != null) {
                gate.pass();
            }
            return invocation.callRealMethod();
        }).when(factory).getConnection();
        return factory;
    }

    private RedisMessageListenerContainer pausable(RedisMessageListenerContainer container) {
        var pausable = spy(container);
        doAnswer(invocation -> {
            Gate gate = beforeWaiting.get();
            if (gate != null) {
                gate.pass();
            }
            return invocation.callRealMethod();
        }).when(pausable).getMaxSubscriptionRegistrationWaitingTime();
        return pausable;
    }

    private static Viewer viewer(long channelId) throws Exception {
        var session = mock(WebSocketSession.class);
        var received = new LinkedBlockingQueue<String>();
        when(session.getId()).thenReturn("viewer-" + channelId);
        when(session.getAttributes()).thenReturn(Map.of("channelId", channelId));
        when(session.isOpen()).thenReturn(true);
        doAnswer(invocation -> received.add(invocation.<TextMessage>getArgument(0).getPayload()))
                .when(session).sendMessage(any());
        return new Viewer(session, received);
    }

    // 끝나지 않는 입장이 남아도 테스트 JVM이 종료되게 데몬 스레드에서 돌린다
    private Running run(Runnable action, Gate gate) {
        var done = new CompletableFuture<Void>();
        var thread = new Thread(() -> {
            beforeWaiting.set(gate);
            try {
                action.run();
                done.complete(null);
            } catch (Throwable failure) {
                done.completeExceptionally(failure);
            }
        });
        thread.setDaemon(true);
        thread.start();
        return new Running(thread, done);
    }

    private static void awaitUntil(Callable<Boolean> condition) {
        await().atMost(Duration.ofSeconds(5)).pollInterval(Duration.ofMillis(5)).until(condition);
    }

    private record Viewer(WebSocketSession session, BlockingQueue<String> received) {
        String next() throws InterruptedException {
            return received.poll(5, TimeUnit.SECONDS);
        }
    }

    private record Running(Thread thread, CompletableFuture<Void> done) {
        boolean isDone() {
            return done.isDone();
        }

        void finish() throws Exception {
            done.get(5, TimeUnit.SECONDS);
        }
    }

    private static final class Gate {
        private final CountDownLatch reached = new CountDownLatch(1);
        private final CountDownLatch opened = new CountDownLatch(1);

        void pass() throws InterruptedException {
            reached.countDown();
            opened.await();
        }

        boolean isReached() {
            return reached.getCount() == 0;
        }

        void open() {
            opened.countDown();
        }
    }

    // 웹 서버를 포함한 다른 시작 단계보다 먼저 시작한다
    private final class EarliestBean implements SmartLifecycle {
        private boolean listeningAtStart;
        private boolean running;

        @Override
        public void start() {
            listeningAtStart = context.getBean(RedisMessageListenerContainer.class).isListening();
            running = true;
        }

        @Override
        public void stop() {
            running = false;
        }

        @Override
        public boolean isRunning() {
            return running;
        }

        @Override
        public int getPhase() {
            return Integer.MIN_VALUE;
        }
    }
}
