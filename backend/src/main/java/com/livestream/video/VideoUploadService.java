package com.livestream.video;

import com.livestream.channel.ChannelMapper;
import com.livestream.common.error.BusinessException;
import com.livestream.common.error.ErrorCode;
import java.time.Clock;
import java.time.Instant;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

@Service
class VideoUploadService {
    static final long MAX_BYTES = 314572800;
    private final ChannelMapper channels;
    private final VideoMapper mapper;
    private final VideoQuotaService quota;
    private final UploadRateLimiter limiter;
    private final StudioVideoService studio;
    private final VideoStore store;
    private final TransactionTemplate tx;
    private final Clock clock;

    VideoUploadService(ChannelMapper channels, VideoMapper mapper, VideoQuotaService quota,
                       UploadRateLimiter limiter, StudioVideoService studio, VideoStore store,
                       TransactionTemplate tx, Clock clock) {
        this.channels = channels;
        this.mapper = mapper;
        this.quota = quota;
        this.limiter = limiter;
        this.studio = studio;
        this.store = store;
        this.tx = tx;
        this.clock = clock;
    }

    UploadTicket start(long memberId, UploadRequest request) {
        if (!store.configured()) throw new BusinessException(ErrorCode.VIDEO_STORE_UNAVAILABLE);
        if (request.sizeBytes() > MAX_BYTES) throw new BusinessException(ErrorCode.VIDEO_TOO_LARGE);
        if (request.sizeBytes() < 1 || request.title() == null) throw new BusinessException(ErrorCode.INVALID_INPUT);
        studio.validate(request.title(), request.categoryId(), request.tags());
        long channelId = channels.findByMemberId(memberId)
                .orElseThrow(() -> new BusinessException(ErrorCode.CHANNEL_NOT_FOUND)).getId();
        String key = VideoQuotaService.newKey();
        store.configureCors();
        var token = limiter.acquire(channelId);
        try {
            return tx.execute(status -> {
                Instant now = clock.instant();
                if (request.replacePrevious()) {
                    mapper.lockQuota("UPLOAD");
                    mapper.replaceUpload(channelId, now);
                }
                quota.reserveUpload(channelId, request.sizeBytes());
                mapper.insertUpload(channelId, request, key, now);
                long id = mapper.uploadId(key);
                studio.insertTags(id, request.tags());
                return store.signPut(id, key, request.sizeBytes());
            });
        } catch (BusinessException failure) {
            if (failure.getCode() == ErrorCode.VIDEO_STORAGE_FULL || failure.getCode() == ErrorCode.VIDEO_UPLOAD_IN_PROGRESS) {
                token.ifPresent(value -> limiter.release(channelId, value));
            }
            throw failure;
        }
    }

    @Transactional
    void complete(long memberId, long videoId) {
        if (mapper.completeUpload(memberId, videoId, clock.instant()) == 0
                && !mapper.ownsCompletedUpload(memberId, videoId)) {
            throw new BusinessException(ErrorCode.VIDEO_NOT_FOUND);
        }
    }

    @Transactional
    void expireUploads(Instant now) {
        mapper.expireUploads(now.minusSeconds(4200), now);
    }
}
