package com.livestream.broadcast;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.mockito.Mockito.mock;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.nio.file.Path;
import java.nio.file.Files;
import java.time.Duration;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.LongStream;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.utility.DockerImageName;

@Testcontainers
class ThumbnailRoundRedisTest {

    private static final String LOCK_KEY = "thumbnail:round:lock";

    @Container
    private static final GenericContainer<?> REDIS = new GenericContainer<>(DockerImageName.parse("redis:8.8.4-alpine"))
            .withExposedPorts(6379);

    private static LettuceConnectionFactory connectionFactory;
    private static StringRedisTemplate redis;

    @TempDir
    Path directory;

    @BeforeAll
    static void connectRedis() {
        connectionFactory = new LettuceConnectionFactory(REDIS.getHost(), REDIS.getMappedPort(6379));
        connectionFactory.afterPropertiesSet();
        redis = new StringRedisTemplate(connectionFactory);
    }

    @AfterEach
    void cleanLock() {
        redis.delete(LOCK_KEY);
    }

    @AfterAll
    static void closeRedis() {
        connectionFactory.destroy();
    }

    @Nested
    @DisplayName("run")
    class Run {

        @Test
        @DisplayName("should skip all captures when another server owns the round lock")
        void skipsWhenOtherServerOwnsLock() {
            BroadcastMapper mapper = mock(BroadcastMapper.class);
            redis.opsForValue().set(LOCK_KEY, "other-owner", Duration.ofSeconds(60));
            assertThat(redis.opsForValue().get(LOCK_KEY)).isEqualTo("other-owner");

            var result = new ThumbnailRound(mapper, redis, new ThumbnailFiles(directory)).run();

            assertThat(result).isEmpty();
            verifyNoInteractions(mapper);
            assertThat(redis.opsForValue().get(LOCK_KEY)).isEqualTo("other-owner");
        }

        @Test
        @DisplayName("should acquire the owner-token lock for 60 seconds and release it upon completing its own round")
        void acquiresWithLeaseAndReleasesItsOwnLock() {
            BroadcastMapper mapper = mock(BroadcastMapper.class);
            when(mapper.findLiveBroadcasts()).thenAnswer(invocation -> {
                assertThat(redis.opsForValue().get(LOCK_KEY)).isNotBlank();
                assertThat(redis.getExpire(LOCK_KEY, TimeUnit.MILLISECONDS)).isBetween(58_000L, 60_000L);
                return List.of();
            });

            var result = new ThumbnailRound(mapper, redis, new ThumbnailFiles(directory)).run();

            assertThat(result).isPresent();
            verify(mapper).findLiveBroadcasts();
            assertThat(redis.hasKey(LOCK_KEY)).isFalse();
        }

        @Test
        @DisplayName("should preserve the replacement owner's lock when the first owner's lease expires mid-round")
        void preservesReplacementOwnerLock() throws Exception {
            CompletableFuture<String> firstToken = new CompletableFuture<>();
            CompletableFuture<String> secondToken = new CompletableFuture<>();
            CountDownLatch finishFirst = new CountDownLatch(1);
            CountDownLatch finishSecond = new CountDownLatch(1);
            ThumbnailRound first = blockedRound(firstToken, finishFirst);
            ThumbnailRound second = blockedRound(secondToken, finishSecond);

            try (var executor = Executors.newFixedThreadPool(2)) {
                try {
                    var firstDone = CompletableFuture.supplyAsync(first::run, executor);
                    String previousOwner = awaitOwner(firstToken, firstDone);
                    assertThat(redis.expire(LOCK_KEY, Duration.ofMillis(50))).isTrue();
                    await().atMost(Duration.ofSeconds(2)).until(() -> Boolean.FALSE.equals(redis.hasKey(LOCK_KEY)));

                    var secondDone = CompletableFuture.supplyAsync(second::run, executor);
                    String currentOwner = awaitOwner(secondToken, secondDone);
                    assertThat(currentOwner).isNotEqualTo(previousOwner);
                    long replacementLease = redis.getExpire(LOCK_KEY, TimeUnit.MILLISECONDS);
                    assertThat(replacementLease).isPositive();

                    finishFirst.countDown();
                    assertThat(firstDone.get(5, TimeUnit.SECONDS)).isPresent();

                    assertThat(redis.opsForValue().get(LOCK_KEY)).isEqualTo(currentOwner);
                    assertThat(redis.getExpire(LOCK_KEY, TimeUnit.MILLISECONDS)).isBetween(1L, replacementLease);
                    finishSecond.countDown();
                    assertThat(secondDone.get(5, TimeUnit.SECONDS)).isPresent();
                } finally {
                    finishFirst.countDown();
                    finishSecond.countDown();
                }
            }
        }

        @Test
        @DisplayName("should skip captures when the first owner is released from a blocked live query after its lease expires and the replacement owner has entered four captures")
        void expiredOwnerSkipsCapturesWhileReplacementIsWorking() throws Exception {
            BroadcastMapper firstMapper = mock(BroadcastMapper.class);
            BroadcastMapper replacementMapper = mock(BroadcastMapper.class);
            List<LiveBroadcast> firstLive = broadcasts(21, 24);
            List<LiveBroadcast> replacementLive = broadcasts(31, 34);
            CompletableFuture<String> firstOwner = new CompletableFuture<>();
            CountDownLatch releaseFirstQuery = new CountDownLatch(1);
            CountDownLatch replacementCaptures = new CountDownLatch(4);
            CountDownLatch releaseReplacement = new CountDownLatch(1);
            AtomicInteger expiredOwnerStarts = new AtomicInteger();
            AtomicInteger active = new AtomicInteger();
            AtomicInteger peak = new AtomicInteger();
            when(firstMapper.findLiveBroadcasts()).thenAnswer(invocation -> {
                firstOwner.complete(redis.opsForValue().get(LOCK_KEY));
                assertThat(releaseFirstQuery.await(10, TimeUnit.SECONDS)).isTrue();
                return firstLive;
            });
            when(replacementMapper.findLiveBroadcasts()).thenReturn(replacementLive);
            when(replacementMapper.findLiveIdByChannelId(anyLong())).thenAnswer(invocation ->
                    Optional.of(1000L + invocation.<Long>getArgument(0)));
            var first = spy(new ThumbnailRound(firstMapper, redis, new ThumbnailFiles(directory)));
            var replacement = spy(new ThumbnailRound(replacementMapper, redis, new ThumbnailFiles(directory)));
            doAnswer(invocation -> {
                expiredOwnerStarts.incrementAndGet();
                peak.accumulateAndGet(active.incrementAndGet(), Math::max);
                try {
                    Files.writeString(invocation.getArgument(1), "expired owner's frame");
                    return true;
                } finally {
                    active.decrementAndGet();
                }
            }).when(first).captureFrame(anyLong(), any(Path.class));
            doAnswer(invocation -> {
                peak.accumulateAndGet(active.incrementAndGet(), Math::max);
                replacementCaptures.countDown();
                try {
                    assertThat(releaseReplacement.await(10, TimeUnit.SECONDS)).isTrue();
                    Files.writeString(invocation.getArgument(1), "replacement owner's frame");
                    return true;
                } finally {
                    active.decrementAndGet();
                }
            }).when(replacement).captureFrame(anyLong(), any(Path.class));

            try (var executor = Executors.newFixedThreadPool(2)) {
                try {
                    var firstDone = CompletableFuture.supplyAsync(first::run, executor);
                    String firstToken = awaitOwner(firstOwner, firstDone);
                    assertThat(redis.expire(LOCK_KEY, Duration.ofMillis(50))).isTrue();
                    await().atMost(Duration.ofSeconds(2)).until(() -> Boolean.FALSE.equals(redis.hasKey(LOCK_KEY)));
                    var replacementDone = CompletableFuture.supplyAsync(replacement::run, executor);
                    assertThat(replacementCaptures.await(5, TimeUnit.SECONDS)).isTrue();
                    String replacementToken = redis.opsForValue().get(LOCK_KEY);
                    assertThat(replacementToken).isNotBlank().isNotEqualTo(firstToken);
                    assertThat(active).hasValue(4);

                    releaseFirstQuery.countDown();
                    firstDone.get(5, TimeUnit.SECONDS);

                    assertThat(expiredOwnerStarts.get()).as("expired owner starts (peak concurrent captures: %s)", peak.get())
                            .isZero();
                    assertThat(peak).hasValue(4);
                    releaseReplacement.countDown();
                    assertThat(replacementDone.get(5, TimeUnit.SECONDS).orElseThrow().successes()).isEqualTo(4);
                } finally {
                    releaseFirstQuery.countDown();
                    releaseReplacement.countDown();
                }
            }
        }
    }

    private static List<LiveBroadcast> broadcasts(long first, long last) {
        var started = LocalDateTime.now(ZoneOffset.UTC).minusMinutes(1);
        return LongStream.rangeClosed(first, last).mapToObj(channel -> new LiveBroadcast(channel + 1000, channel, started)).toList();
    }

    private ThumbnailRound blockedRound(CompletableFuture<String> owner, CountDownLatch finish) {
        BroadcastMapper mapper = mock(BroadcastMapper.class);
        when(mapper.findLiveBroadcasts()).thenAnswer(invocation -> {
            owner.complete(redis.opsForValue().get(LOCK_KEY));
            assertThat(finish.await(10, TimeUnit.SECONDS)).isTrue();
            return List.of();
        });
        return new ThumbnailRound(mapper, redis, new ThumbnailFiles(directory));
    }

    private static String awaitOwner(CompletableFuture<String> owner, CompletableFuture<?> finished) throws Exception {
        try {
            CompletableFuture.anyOf(owner, finished).get(5, TimeUnit.SECONDS);
        } catch (ExecutionException ex) {
            if (ex.getCause() instanceof RuntimeException problem) {
                throw problem;
            }
            throw ex;
        }
        assertThat(owner.isDone()).isTrue();
        String token = owner.join();
        assertThat(token).isNotBlank();
        return token;
    }
}
