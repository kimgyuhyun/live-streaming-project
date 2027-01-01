package com.livestream.broadcast;

import java.io.IOException;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.stereotype.Component;

@Component
class ThumbnailRound {

    private static final Logger log = LoggerFactory.getLogger(ThumbnailRound.class);
    private static final String LOCK_KEY = "thumbnail:round:lock";
    private static final Duration LOCK_TTL = Duration.ofSeconds(60);
    private static final Duration REFRESH_INTERVAL = Duration.ofMinutes(5);
    private static final int ROUND_LIMIT = 20;
    private static final int CONCURRENCY = 4;
    private static final int CAPTURE_TIMEOUT_SECONDS = 10;
    private static final long START_RESERVE_MILLIS = 1000;
    private static final long REQUIRED_LEASE_MILLIS = TimeUnit.SECONDS.toMillis(CAPTURE_TIMEOUT_SECONDS)
            + START_RESERVE_MILLIS;

    private static final RedisScript<Long> CAN_START_CAPTURE = RedisScript.of("""
            if redis.call('GET', KEYS[1]) == ARGV[1] and redis.call('PTTL', KEYS[1]) > tonumber(ARGV[2]) then
                return 1
            end
            return 0
            """, Long.class);

    private static final RedisScript<Long> RELEASE_LOCK = RedisScript.of("""
            if redis.call('GET', KEYS[1]) == ARGV[1] then
                return redis.call('DEL', KEYS[1])
            end
            return 0
            """, Long.class);

    private final BroadcastMapper broadcastMapper;
    private final StringRedisTemplate redis;
    private final ThumbnailFiles files;

    ThumbnailRound(BroadcastMapper broadcastMapper, StringRedisTemplate redis, ThumbnailFiles files) {
        this.broadcastMapper = broadcastMapper;
        this.redis = redis;
        this.files = files;
    }

    Optional<RoundResult> run() {
        long started = System.nanoTime();
        String owner = UUID.randomUUID().toString();
        if (!Boolean.TRUE.equals(redis.opsForValue().setIfAbsent(LOCK_KEY, owner, LOCK_TTL))) {
            return Optional.empty();
        }
        try {
            List<LiveBroadcast> targets = selectTargets(broadcastMapper.findLiveBroadcasts(), Instant.now());
            List<Callable<Boolean>> captures = targets.stream().<Callable<Boolean>>map(broadcast -> () -> {
                long channelId = broadcast.channelId();
                return files.replace(channelId,
                        output -> canStartCapture(owner, started) && captureFrame(channelId, output),
                        () -> broadcastMapper.findLiveIdByChannelId(channelId).filter(id -> id == broadcast.id()).isPresent());
            }).toList();
            int successes = captureAll(captures);
            RoundResult result = new RoundResult(targets.size(), successes, targets.size() - successes,
                    TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started));
            log.info("썸네일 회차 targets={} successes={} failures={} elapsedMs={}", result.targets(),
                    result.successes(), result.failures(), result.elapsedMs());
            return Optional.of(result);
        } finally {
            redis.execute(RELEASE_LOCK, List.of(LOCK_KEY), owner);
        }
    }

    private boolean canStartCapture(String owner, long started) {
        long checkStarted = System.nanoTime();
        long remaining = LOCK_TTL.toMillis() - TimeUnit.NANOSECONDS.toMillis(checkStarted - started);
        if (remaining <= REQUIRED_LEASE_MILLIS) {
            return false;
        }
        Long allowed = redis.execute(CAN_START_CAPTURE, List.of(LOCK_KEY), owner, Long.toString(REQUIRED_LEASE_MILLIS));
        return Long.valueOf(1).equals(allowed)
                && TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - checkStarted) < START_RESERVE_MILLIS;
    }

    List<LiveBroadcast> selectTargets(List<LiveBroadcast> live, Instant now) {
        Instant refreshCutoff = now.minus(REFRESH_INTERVAL);
        return live.stream().map(broadcast -> {
            Instant started = broadcast.startedAt().toInstant(ZoneOffset.UTC);
            Optional<Instant> currentFile = files.lastModified(broadcast.channelId())
                    .filter(modified -> !modified.isBefore(started));
            return new Target(broadcast, currentFile.isPresent(), currentFile.orElse(started));
        }).filter(target -> !target.refresh() || !target.timestamp().isAfter(refreshCutoff))
                .sorted(Comparator.comparing(Target::refresh).thenComparing(Target::timestamp)
                        .thenComparingLong(target -> target.broadcast().id()))
                .limit(ROUND_LIMIT).map(Target::broadcast).toList();
    }

    List<String> ffmpegCommand(long channelId, Path output) {
        return List.of("ffmpeg", "-nostdin", "-hide_banner", "-loglevel", "error", "-y", "-threads", "1", "-i",
                "rtmp://mediamtx:1935/live/" + channelId, "-frames:v", "1", "-vf", "scale=640:-2",
                "-q:v", "5", "-update", "1", output.toString());
    }

    boolean captureFrame(long channelId, Path output) {
        Process process = null;
        try {
            process = new ProcessBuilder(ffmpegCommand(channelId, output))
                    .redirectOutput(ProcessBuilder.Redirect.DISCARD).redirectError(ProcessBuilder.Redirect.DISCARD)
                    .start();
            if (process.waitFor(CAPTURE_TIMEOUT_SECONDS, TimeUnit.SECONDS)) {
                return process.exitValue() == 0;
            }
            process.destroyForcibly().waitFor();
        } catch (IOException ex) {
            log.warn("ffmpeg 실행 실패 channelId={} cause={}", channelId, ex.getClass().getSimpleName());
        } catch (InterruptedException ex) {
            if (process != null) {
                process.destroyForcibly().onExit().join();
            }
            Thread.currentThread().interrupt();
        }
        return false;
    }

    private int captureAll(List<Callable<Boolean>> captures) {
        int successes = 0;
        try (var pool = Executors.newFixedThreadPool(CONCURRENCY)) {
            for (var result : pool.invokeAll(captures)) {
                try {
                    if (result.get()) {
                        successes++;
                    }
                } catch (ExecutionException ex) {
                    log.warn("썸네일 작업 실패 cause={}", ex.getCause().getClass().getSimpleName());
                }
            }
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
        }
        return successes;
    }

    private record Target(LiveBroadcast broadcast, boolean refresh, Instant timestamp) {
    }

    record RoundResult(int targets, int successes, int failures, long elapsedMs) {
    }
}
