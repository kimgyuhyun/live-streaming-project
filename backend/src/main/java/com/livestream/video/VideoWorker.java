package com.livestream.video;

import java.time.Clock;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

@Component
class VideoWorker {
    private static final Logger log = LoggerFactory.getLogger(VideoWorker.class);
    private static final int LEASE_SECONDS = 300;
    private final VideoMapper mapper;
    private final ReplayProcessor processor;
    private final UploadProcessor uploads;
    private final Clock clock;
    private final VideoCleanup cleanup;

    VideoWorker(VideoMapper mapper, ReplayProcessor processor, Clock clock, VideoCleanup cleanup, UploadProcessor uploads) {
        this.uploads = uploads;
        this.cleanup = cleanup;
        this.mapper = mapper;
        this.processor = processor;
        this.clock = clock;
    }

    void runOnce() {
        claim(clock.instant()).ifPresent(claim -> {
            long start = System.nanoTime();
            try (var heartbeat = java.util.concurrent.Executors.newSingleThreadScheduledExecutor()) {
                var renewal = heartbeat.scheduleAtFixedRate(() -> {
                    try {
                        renew(claim);
                    } catch (RuntimeException failure) {
                        // 예외가 밖으로 나가면 다음 연장이 실행되지 않는다. 만료가 5분이라 다음 분의 연장이 이어받는다.
                        log.warn("영상 선점 연장 실패 id={} cause={}", claim.videoId(), failure.getClass().getSimpleName());
                    }
                }, 1, 1, TimeUnit.MINUTES);
                try {
                    var deletion = mapper.deletion(claim);
                    if (deletion.isPresent()) cleanup.delete(claim, deletion.get());
                    else if (mapper.job(claim).filter(job -> job.broadcastId() == null).isPresent()) uploads.process(claim);
                    else processor.process(claim);
                } catch (RuntimeException failure) {
                    log.warn("영상 저장 실패 id={} cause={}", claim.videoId(), failure.getClass().getSimpleName());
                    mapper.job(claim).ifPresent(job -> {
                        if (job.failureReason() != null) {
                            mapper.fail(claim, job.failureReason(), clock.instant().plusSeconds(600));
                            return;
                        }
                        Instant next = job.attempts() >= 5 ? null :
                                clock.instant().plusSeconds(60L << (job.attempts() - 1));
                        mapper.fail(claim, next == null ? "STORE_FAILED" : null, next);
                    });
                } finally {
                    renewal.cancel(false);
                    log.info("영상 작업 종료 id={} elapsedMs={}", claim.videoId(),
                            TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start));
                }
            }
        });
    }

    void deleteCancelledUpload() {
        Instant now = clock.instant();
        claim(now, mapper.nextCancelledUpload(now)).ifPresent(claim ->
                mapper.deletion(claim).ifPresent(row -> cleanup.delete(claim, row)));
    }

    Optional<Claim> claim(Instant now) {
        return claim(now, mapper.next(now));
    }

    private Optional<Claim> claim(Instant now, Optional<Long> candidate) {
        return candidate.flatMap(id -> {
            var claim = new Claim(id, UUID.randomUUID().toString(), now.plusSeconds(LEASE_SECONDS));
            Instant cutoff = StudioVideoService.cutoff(now);
            if (mapper.acquire(claim, now, cutoff) == 1) return Optional.of(claim);
            // 정리 회차가 실패해도 기한이 지나거나 다섯 번째 선점이 만료된 작업은 끝낸다.
            mapper.expire(id, now, cutoff);
            return Optional.empty();
        });
    }

    void renew(Claim claim) {
        Instant now = clock.instant();
        mapper.renew(claim, now, now.plusSeconds(LEASE_SECONDS));
    }
}
