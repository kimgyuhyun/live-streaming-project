package com.livestream.video;

import java.util.List;
import java.util.UUID;
import java.time.Duration;
import java.util.concurrent.TimeUnit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnProperty(name = "app.scheduling.enabled", havingValue = "true", matchIfMissing = true)
class VideoScheduler {
    private static final Logger log = LoggerFactory.getLogger(VideoScheduler.class);
    private static final String KEY = "video:recording:lock";
    private static final RedisScript<Long> RELEASE = RedisScript.of(
            "if redis.call('get',KEYS[1]) == ARGV[1] then return redis.call('del',KEYS[1]) end return 0", Long.class);
    private final RecordingService recording;
    private final VideoCleanup cleanup;
    private final java.time.Clock clock;
    private final VideoWorker worker;
    private final StringRedisTemplate redis;
    private final VideoStore store;
    private final VideoViewService views;
    private final VideoUploadService uploads;
    private final ChatLogRound chatLogs;

    VideoScheduler(VideoViewService views, RecordingService recording, VideoWorker worker, StringRedisTemplate redis, VideoStore store,
                   VideoCleanup cleanup, java.time.Clock clock, VideoUploadService uploads, ChatLogRound chatLogs) {
        this.chatLogs = chatLogs;
        this.uploads = uploads;
        this.views = views;
        this.cleanup = cleanup;
        this.clock = clock;
        this.recording = recording;
        this.worker = worker;
        this.redis = redis;
        this.store = store;
    }

    @Scheduled(fixedDelay = 10, timeUnit = TimeUnit.SECONDS)
    void saveChat() {
        chatLogs.move();
    }

    @Scheduled(cron = "0 * * * * *")
    void flushViews() {
        views.flush();
    }

    @Scheduled(fixedRate = 10, timeUnit = TimeUnit.SECONDS)
    void reclaimUploads() {
        uploads.expireUploads(clock.instant());
        if (store.configured()) worker.deleteCancelledUpload();
    }

    @Scheduled(fixedDelay = 10, timeUnit = TimeUnit.SECONDS)
    void reconcile() {
        if (!store.configured()) return;
        String owner = UUID.randomUUID().toString();
        try {
            if (Boolean.TRUE.equals(redis.opsForValue().setIfAbsent(KEY, owner, Duration.ofSeconds(10)))) {
                recording.reconcile();
            }
        } catch (RuntimeException e) {
            log.warn("녹화 대조 실패 cause={}", e.getClass().getSimpleName());
        } finally {
            redis.execute(RELEASE, List.of(KEY), owner);
        }
    }

    @Scheduled(fixedRate = 1, timeUnit = TimeUnit.HOURS)
    void sweep() {
        if (store.configured() && Boolean.TRUE.equals(redis.opsForValue()
                .setIfAbsent("video:cleanup:lock", UUID.randomUUID().toString(), Duration.ofHours(1)))) {
            cleanup.sweep(clock.instant());
        }
    }

    @Scheduled(fixedDelay = 10, timeUnit = TimeUnit.SECONDS)
    void save() {
        if (store.configured()) worker.runOnce();
    }
}
