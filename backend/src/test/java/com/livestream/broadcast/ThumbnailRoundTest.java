package com.livestream.broadcast;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.RETURNS_DEEP_STUBS;
import static org.mockito.Mockito.RETURNS_SELF;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockConstruction;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.withSettings;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.stream.LongStream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.RedisScript;

class ThumbnailRoundTest {

    private static final Instant NOW = Instant.parse("2026-12-04T02:00:00Z");

    @TempDir
    Path directory;
    @TempDir
    Path lockDirectory;

    private final BroadcastMapper mapper = mock(BroadcastMapper.class);
    private final StringRedisTemplate redis = mock(StringRedisTemplate.class, RETURNS_DEEP_STUBS);
    private ThumbnailRound round;

    @BeforeEach
    void setUp() {
        when(redis.opsForValue().setIfAbsent(eq("thumbnail:round:lock"), anyString(), eq(Duration.ofSeconds(60))))
                .thenReturn(true);
        when(redis.execute(org.mockito.ArgumentMatchers.<RedisScript<Long>>any(), eq(List.of("thumbnail:round:lock")),
                anyString(), anyString())).thenReturn(1L);
        when(mapper.findLiveIdByChannelId(anyLong())).thenAnswer(invocation ->
                Optional.of(1000L + invocation.<Long>getArgument(0)));
        round = spy(new ThumbnailRound(mapper, redis, new ThumbnailFiles(directory, lockDirectory.resolve(".thumbnail.lock"))));
    }

    @Nested
    @DisplayName("selectTargets")
    class SelectTargets {

        @Test
        @DisplayName("should place missing thumbnails before refreshes and order missing channels by broadcast start")
        void prioritizesMissingByStart() throws IOException {
            existingThumbnail(22, NOW.minusSeconds(360));

            assertThat(round.selectTargets(List.of(
                    live(22, NOW.minusSeconds(900)), live(21, NOW.minusSeconds(40)), live(23, NOW.minusSeconds(50))), NOW))
                    .extracting(LiveBroadcast::channelId).containsExactly(23L, 21L, 22L);
        }

        @Test
        @DisplayName("should order refreshes by oldest thumbnail first when all thumbnails are at least five minutes old")
        void ordersRefreshesByOldestFile() throws IOException {
            existingThumbnail(21, NOW.minusSeconds(300).minusMillis(1));
            existingThumbnail(22, NOW.minusSeconds(600));

            assertThat(round.selectTargets(List.of(live(21, NOW.minusSeconds(900)), live(22, NOW.minusSeconds(800))), NOW))
                    .extracting(LiveBroadcast::channelId).containsExactly(22L, 21L);
        }

        @Test
        @DisplayName("should exclude a thumbnail aged four minutes and fifty-nine seconds and one just below five minutes")
        void skipsFreshFiles() throws IOException {
            existingThumbnail(21, NOW.minusSeconds(299));
            existingThumbnail(22, NOW.minusSeconds(300).plusMillis(1));

            assertThat(round.selectTargets(List.of(live(21, NOW.minusSeconds(400)), live(22, NOW.minusSeconds(400))), NOW))
                    .isEmpty();
        }

        @Test
        @DisplayName("should include a thumbnail exactly five minutes old")
        void includesFiveMinuteFile() throws IOException {
            existingThumbnail(21, NOW.minusSeconds(300));

            assertThat(round.selectTargets(List.of(live(21, NOW.minusSeconds(400))), NOW))
                    .extracting(LiveBroadcast::channelId).containsExactly(21L);
        }

        @Test
        @DisplayName("should put a file dated before the current broadcast ahead of a six minute old refresh")
        void prioritizesPreviousBroadcastFiles() throws IOException {
            Instant start = NOW.minusSeconds(10);
            existingThumbnail(21, start.minusSeconds(60));
            existingThumbnail(22, NOW.minusSeconds(360));
            existingThumbnail(23, start.minusMillis(1));

            assertThat(round.selectTargets(List.of(live(22, NOW.minusSeconds(600)), live(23, start.plusSeconds(1)),
                    live(21, start)), NOW)).extracting(LiveBroadcast::channelId).containsExactly(21L, 23L, 22L);
        }

        @Test
        @DisplayName("should keep a fresh thumbnail when its file time is exactly the broadcast start or just after it")
        void keepsFilesFromCurrentBroadcast() throws IOException {
            Instant start = NOW.minusSeconds(10);
            existingThumbnail(21, start);
            existingThumbnail(22, start.plusMillis(1));

            assertThat(round.selectTargets(List.of(live(21, start), live(22, start)), NOW)).isEmpty();
        }
    }

    @Nested
    @DisplayName("run")
    class Run {

        @Test
        @DisplayName("should reject a previous broadcast frame when its capture pauses before writing and the same channel ends and starts a new broadcast")
        void rejectsPreviousBroadcastFrame() throws Exception {
            long channelId = 21L;
            LiveBroadcast first = live(channelId, Instant.now().minusSeconds(900));
            AtomicLong liveId = new AtomicLong(first.id());
            when(mapper.findLiveBroadcasts()).thenReturn(List.of(first));
            when(mapper.findLiveIdByChannelId(channelId)).thenAnswer(invocation -> Optional.of(liveId.get()));
            doAnswer(invocation -> { liveId.set(0); return 1; }).when(mapper)
                    .endLive(first.id(), new BroadcastMapper.EndMetrics(null, null, null, null, null, null, null));
            doAnswer(invocation -> { liveId.set(1022L); return null; }).when(mapper).insertLive(channelId);
            BroadcastService hook = new BroadcastService(mapper, mock(MediaMtxClient.class), null,
                    new ThumbnailFiles(directory, lockDirectory.resolve(".thumbnail.lock")));
            CompletableFuture<Void> frameRead = new CompletableFuture<>();
            CountDownLatch finishCapture = new CountDownLatch(1);
            Path published = directory.resolve("21.jpg");
            existingThumbnail(channelId, Instant.now().minusSeconds(400));
            doAnswer(invocation -> {
                assertThat(liveId.get()).isEqualTo(first.id());
                frameRead.complete(null);
                assertThat(finishCapture.await(5, TimeUnit.SECONDS)).isTrue();
                assertThat(liveId.get()).isEqualTo(1022L);
                return writeFrame(invocation.getArgument(1), "previous broadcast frame");
            }).when(round).captureFrame(eq(channelId), org.mockito.ArgumentMatchers.any(Path.class));

            try (var executor = Executors.newSingleThreadExecutor()) {
                var finished = CompletableFuture.supplyAsync(round::run, executor);
                try {
                    awaitStart(frameRead, finished);
                    hook.onUnavailable("live/21");
                    assertThat(published).doesNotExist();
                    hook.onAvailable("live/21");
                    assertThat(liveId.get()).isEqualTo(1022L);
                } finally {
                    finishCapture.countDown();
                }
                var result = finished.get(5, TimeUnit.SECONDS).orElseThrow();
                assertThat(published).doesNotExist();
                assertThat(result.failures()).isEqualTo(1);
            }
        }

        @Test
        @DisplayName("should capture all 19 eligible broadcasts when the round is below its limit")
        void capturesBelowLimit() throws IOException {
            assertCapturedCount(19, 19);
        }

        @Test
        @DisplayName("should capture all 20 eligible broadcasts when the round meets its limit")
        void capturesAtLimit() throws IOException {
            assertCapturedCount(20, 20);
        }

        @Test
        @DisplayName("should capture exactly 20 eligible broadcasts when 21 or 25 are eligible")
        void capsCapturesAtTwenty() throws IOException {
            assertCapturedCount(21, 20);
            try (var entries = Files.list(directory)) {
                for (Path file : entries.toList()) {
                    Files.delete(file);
                }
            }
            assertCapturedCount(25, 20);
        }

        @Test
        @DisplayName("should allow four overlapping three-second captures and queue the fifth until one finishes")
        void boundsConcurrentCaptures() throws Exception {
            when(mapper.findLiveBroadcasts()).thenReturn(liveBroadcasts(20));
            CompletableFuture<Void> firstFourStarted = new CompletableFuture<>();
            CountDownLatch releaseFirstFour = new CountDownLatch(1);
            CountDownLatch fifthStarted = new CountDownLatch(1);
            AtomicInteger started = new AtomicInteger();
            AtomicInteger active = new AtomicInteger();
            AtomicInteger maximum = new AtomicInteger();
            doAnswer(invocation -> {
                maximum.accumulateAndGet(active.incrementAndGet(), Math::max);
                int number = started.incrementAndGet();
                if (number == 4) {
                    firstFourStarted.complete(null);
                } else if (number == 5) {
                    fifthStarted.countDown();
                }
                try {
                    if (number <= 4) {
                        assertThat(releaseFirstFour.await(5, TimeUnit.SECONDS)).isTrue();
                    }
                    Thread.sleep(Duration.ofSeconds(3));
                    return writeFrame(invocation.getArgument(1), "complete JPEG");
                } finally {
                    active.decrementAndGet();
                }
            }).when(round).captureFrame(anyLong(), org.mockito.ArgumentMatchers.any(Path.class));

            try (var executor = Executors.newSingleThreadExecutor()) {
                var finished = CompletableFuture.supplyAsync(round::run, executor);
                try {
                    awaitStart(firstFourStarted, finished);
                    assertThat(active).hasValue(4);
                    assertThat(fifthStarted.await(150, TimeUnit.MILLISECONDS)).isFalse();
                } finally {
                    releaseFirstFour.countDown();
                }
                assertThat(finished.get(22, TimeUnit.SECONDS).orElseThrow().successes()).isEqualTo(20);
            }
            assertThat(started).hasValue(20);
            assertThat(maximum).hasValue(4);
        }

        @Test
        @DisplayName("should count a timed-out capture as a failure and leave no new thumbnail for that target")
        void countsTimeoutAsFailure() {
            when(mapper.findLiveBroadcasts()).thenReturn(liveBroadcasts(1));
            doReturn(false).when(round).captureFrame(eq(1L), org.mockito.ArgumentMatchers.any(Path.class));

            var result = round.run().orElseThrow();

            verify(round).captureFrame(eq(1L), org.mockito.ArgumentMatchers.any(Path.class));
            assertThat(result.failures()).isEqualTo(1);
            assertThat(result.successes()).isZero();
            assertThat(directory.resolve("1.jpg")).doesNotExist();
        }

        @Test
        @DisplayName("should publish both successful thumbnails when one of three captures fails")
        void keepsProcessingAfterCaptureFailure() throws IOException {
            when(mapper.findLiveBroadcasts()).thenReturn(liveBroadcasts(3));
            for (long channel : List.of(1L, 2L, 3L)) {
                existingThumbnail(channel, Instant.now().minusSeconds(400));
            }
            doAnswer(invocation -> {
                long channel = invocation.getArgument(0);
                Path output = invocation.getArgument(1);
                return channel != 2 && writeFrame(output, "new JPEG " + channel);
            }).when(round).captureFrame(anyLong(), org.mockito.ArgumentMatchers.any(Path.class));

            round.run();

            assertThat(directory.resolve("1.jpg")).hasContent("new JPEG 1");
            assertThat(directory.resolve("3.jpg")).hasContent("new JPEG 3");
        }

        private void assertCapturedCount(int eligible, int expected) throws IOException {
            when(mapper.findLiveBroadcasts()).thenReturn(liveBroadcasts(eligible));
            doAnswer(invocation -> writeFrame(invocation.getArgument(1), "complete JPEG"))
                    .when(round).captureFrame(anyLong(), org.mockito.ArgumentMatchers.any(Path.class));

            var result = round.run().orElseThrow();

            assertThat(result.targets()).isEqualTo(expected);
            try (var files = Files.list(directory)) {
                assertThat(files.map(Path::getFileName).map(Path::toString)).containsExactlyInAnyOrderElementsOf(
                        LongStream.rangeClosed(1, expected).mapToObj(id -> id + ".jpg").toList());
            }
        }
    }

    @Nested
    @DisplayName("ffmpegCommand")
    class FfmpegCommand {

        @Test
        @DisplayName("should read the RTMP path for channel 21 and request one 640 pixel wide JPEG")
        void readsRtmpAndWritesSingleJpeg() {
            Path output = directory.resolve("21.jpg");

            assertThat(round.ffmpegCommand(21, output)).startsWith("ffmpeg")
                    .containsSubsequence("-i", "rtmp://mediamtx:1935/live/21")
                    .containsSubsequence("-frames:v", "1")
                    .containsSubsequence("-vf", "scale=640:-2")
                    .endsWith(output.toString());
        }

        @Test
        @DisplayName("should decode with one thread when taking a live thumbnail")
        void decodesWithOneThread() {
            assertThat(round.ffmpegCommand(21, directory.resolve("21.jpg")))
                    .containsSubsequence("-threads", "1", "-i", "rtmp://mediamtx:1935/live/21");
        }
    }

    @Nested
    @DisplayName("captureFrame")
    class CaptureFrame {

        @Test
        @DisplayName("should succeed when the process completes within the ten-second wait")
        void succeedsWithinTheLimit() throws Exception {
            Process process = mock(Process.class);
            when(process.waitFor(10, TimeUnit.SECONDS)).thenReturn(true);
            when(process.exitValue()).thenReturn(0);

            try (var builders = mockConstruction(ProcessBuilder.class, withSettings().defaultAnswer(RETURNS_SELF),
                    (builder, context) -> when(builder.start()).thenReturn(process))) {
                assertThat(round.captureFrame(21, directory.resolve("21.jpg"))).isTrue();
                assertThat(builders.constructed()).hasSize(1);
            }
            verify(process).waitFor(10, TimeUnit.SECONDS);
        }

        @Test
        @DisplayName("should terminate and wait for the process to exit when it is still running after ten seconds")
        void terminatesAndReapsTimedOutProcess() throws Exception {
            Process process = mock(Process.class);
            AtomicBoolean terminated = new AtomicBoolean();
            AtomicBoolean reaped = new AtomicBoolean();
            when(process.waitFor(10, TimeUnit.SECONDS)).thenReturn(false);
            when(process.destroyForcibly()).thenAnswer(invocation -> {
                terminated.set(true);
                return process;
            });
            when(process.waitFor()).thenAnswer(invocation -> {
                reaped.set(terminated.get());
                return 137;
            });

            try (var builders = mockConstruction(ProcessBuilder.class, withSettings().defaultAnswer(RETURNS_SELF),
                    (builder, context) -> when(builder.start()).thenReturn(process))) {
                assertThat(round.captureFrame(21, directory.resolve("21.jpg"))).isFalse();
                assertThat(builders.constructed()).hasSize(1);
            }
            verify(process).waitFor(10, TimeUnit.SECONDS);
            assertThat(reaped).isTrue();
        }
    }

    private void existingThumbnail(long channel, Instant modified) throws IOException {
        Path path = Files.writeString(directory.resolve(channel + ".jpg"), "old JPEG");
        Files.setLastModifiedTime(path, FileTime.from(modified));
    }

    private static LiveBroadcast live(long channel, Instant start) {
        return new LiveBroadcast(channel + 1000, channel, LocalDateTime.ofInstant(start, ZoneOffset.UTC));
    }

    private static List<LiveBroadcast> liveBroadcasts(int count) {
        Instant firstStart = Instant.now().minusSeconds(900);
        return LongStream.rangeClosed(1, count).mapToObj(channel -> live(channel, firstStart.plusSeconds(channel))).toList();
    }

    private static boolean writeFrame(Path path, String content) {
        try {
            Files.writeString(path, content);
            return true;
        } catch (IOException ex) {
            throw new UncheckedIOException(ex);
        }
    }

    private static void awaitStart(CompletableFuture<Void> started, CompletableFuture<?> finished) throws Exception {
        try {
            CompletableFuture.anyOf(started, finished).get(5, TimeUnit.SECONDS);
        } catch (ExecutionException ex) {
            if (ex.getCause() instanceof RuntimeException problem) {
                throw problem;
            }
            throw ex;
        }
        assertThat(started.isDone()).isTrue();
    }
}
