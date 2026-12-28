package com.livestream.video;

import java.security.SecureRandom;
import java.time.Clock;
import java.util.Base64;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
class VideoQuotaService {
    private static final SecureRandom RANDOM = new SecureRandom();
    private final VideoMapper mapper;
    private final Clock clock;
    private final long replayBytes;
    private final int recordingSlots;

    VideoQuotaService(VideoMapper mapper, Clock clock, @Value("${app.video.replay-bytes}") long replayBytes,
                      @Value("${app.video.recording-slots}") int recordingSlots) {
        this.mapper = mapper;
        this.clock = clock;
        this.replayBytes = replayBytes;
        this.recordingSlots = recordingSlots;
    }

    @Transactional
    boolean reserveRecording(long broadcastId) {
        lock("RECORDING");
        boolean available = mapper.occupiedSlots() < recordingSlots;
        byte[] bytes = new byte[16];
        RANDOM.nextBytes(bytes);
        String key = "videos/" + Base64.getUrlEncoder().withoutPadding().encodeToString(bytes) + ".mp4";
        if (mapper.begin(broadcastId, key, clock.instant(), available) != 1) return false;
        mapper.copyTags(broadcastId);
        return available;
    }

    @Transactional
    boolean reserveReplay(Claim claim, long bytes) {
        if (bytes <= 0 || bytes > replayBytes) throw new IllegalStateException("다시보기 크기 초과");
        lock("REPLAY");
        if (mapper.lockOwned(claim) == null) return false;
        if (mapper.failExpiredClaim(claim, StudioVideoService.cutoff(clock.instant())) == 1) return false;
        var usage = mapper.usage(claim.videoId());
        if (usage.reserved() != 0 && usage.reserved() != bytes) {
            throw new IllegalStateException("예약한 영상 크기 불일치");
        }
        long shortage = usage.total() - usage.reserved() + bytes - replayBytes;
        if (shortage <= 0) return mapper.reserve(claim, bytes) == 1;
        var now = clock.instant();
        long needed = shortage - usage.deleting();
        if (needed > 0) {
            for (var victim : mapper.oldest()) {
                if (mapper.evict(victim.id(), now) == 1) needed -= victim.bytes();
                if (needed <= 0) break;
            }
        }
        mapper.waitForSpace(claim, now.plusSeconds(10));
        return false;
    }

    private void lock(String kind) {
        if (mapper.lockQuota(kind) == null) throw new IllegalStateException("저장 한도 기준 행 누락");
    }
}
