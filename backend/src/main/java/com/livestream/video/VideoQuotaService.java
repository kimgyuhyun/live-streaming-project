package com.livestream.video;

import com.livestream.common.error.BusinessException;
import com.livestream.common.error.ErrorCode;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Instant;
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
    private final long uploadBytes;

    VideoQuotaService(VideoMapper mapper, Clock clock, @Value("${app.video.replay-bytes}") long replayBytes,
                      @Value("${app.video.recording-slots}") int recordingSlots,
                      @Value("${app.video.upload-bytes}") long uploadBytes) {
        this.mapper = mapper;
        this.clock = clock;
        this.replayBytes = replayBytes;
        this.recordingSlots = recordingSlots;
        this.uploadBytes = uploadBytes;
    }

    @Transactional
    boolean reserveRecording(long broadcastId) {
        lock("RECORDING");
        boolean available = mapper.occupiedSlots() < recordingSlots;
        String key = newKey();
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
            var victims = mapper.oldest();
            // 모두 지워도 자리가 나지 않으면 하나도 지우지 않는다. 회차마다 영상을 다시 읽으므로 간격을 늘린다.
            if (victims.stream().mapToLong(VideoMapper.Victim::bytes).sum() < needed) {
                mapper.waitForSpace(claim, now.plusSeconds(60));
                return false;
            }
            for (var victim : victims) {
                if (mapper.evict(victim.id(), now) == 1) needed -= victim.bytes();
                if (needed <= 0) break;
            }
        }
        mapper.waitForSpace(claim, now.plusSeconds(10));
        return false;
    }

    static String newKey() {
        byte[] bytes = new byte[16];
        RANDOM.nextBytes(bytes);
        return "videos/" + Base64.getUrlEncoder().withoutPadding().encodeToString(bytes) + ".mp4";
    }

    @Transactional
    void reserveUpload(long channelId, UploadRequest request, Instant now) {
        lock("UPLOAD");
        if (request.replacePrevious()) mapper.replaceUpload(channelId, now);
        if (mapper.activeUpload(channelId) != null) {
            throw new BusinessException(ErrorCode.VIDEO_UPLOAD_IN_PROGRESS);
        }
        if (mapper.uploadBytes() > uploadBytes - request.sizeBytes()) {
            throw new BusinessException(ErrorCode.VIDEO_STORAGE_FULL);
        }
    }

    @Transactional
    boolean reserveCopy(Claim claim, long bytes, String copyName) {
        lock("UPLOAD");
        if (mapper.lockOwned(claim) == null) return false;
        if (mapper.uploadBytes() > uploadBytes - bytes) {
            mapper.waitForSpace(claim, clock.instant().plusSeconds(10));
            return false;
        }
        return mapper.reserveCopy(claim, bytes * 2, copyName) == 1;
    }

    private void lock(String kind) {
        if (mapper.lockQuota(kind) == null) throw new IllegalStateException("저장 한도 기준 행 누락");
    }
}
