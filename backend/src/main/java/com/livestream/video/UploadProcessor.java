package com.livestream.video;

import java.io.IOException;
import java.time.Clock;
import org.springframework.stereotype.Component;

@Component
class UploadProcessor {
    private final VideoMapper mapper;
    private final VideoStore store;
    private final VideoQuotaService quota;
    private final VideoConfiguration.Settings settings;
    private final Mp4Inspection inspection;
    private final Clock clock;

    UploadProcessor(VideoMapper mapper, VideoStore store, VideoQuotaService quota,
                    VideoConfiguration.Settings settings, Mp4Inspection inspection, Clock clock) {
        this.mapper = mapper;
        this.store = store;
        this.quota = quota;
        this.settings = settings;
        this.inspection = inspection;
        this.clock = clock;
    }

    void process(Claim claim) {
        if (!store.supportsConditionalPut()) {
            copy(claim);
            return;
        }
        inspect(claim, false);
    }

    void copy(Claim claim) {
        inspect(claim, true);
    }

    private void inspect(Claim claim, boolean copy) {
        try {
            if (!VideoObjectLock.tryRun(settings.recordings(), claim.videoId(), () -> {
                var job = mapper.job(claim).orElse(null);
                if (job == null) return;
                if (job.failureReason() != null) {
                    deleteRejected(claim, job, job.failureReason());
                    return;
                }
                if (copy && !job.sourceReleased()) {
                    try {
                        verify(job.objectName(), job.copyName() == null ? job.sizeBytes() : job.sizeBytes() / 2);
                    } catch (VideoStore.MissingObject missing) {
                        mapper.rejectUpload(claim, "UPLOAD_MISSING");
                        return;
                    } catch (Mp4Inspection.Rejected invalid) {
                        reject(claim, job, invalid);
                        return;
                    }
                }
                if (copy && (!job.sourceReleased() || job.copyName() != null)) {
                    if (!prepareCopy(claim, job)) return;
                    job = mapper.job(claim).orElse(null);
                    if (job == null) return;
                }
                publish(claim, job);
            })) throw new IllegalStateException("업로드 작업 중");
        } catch (IOException failure) {
            throw new IllegalStateException("업로드 확인 실패");
        }
    }

    private boolean prepareCopy(Claim claim, VideoMapper.Job job) {
        if (job.copyName() == null) {
            String name = VideoQuotaService.newKey();
            if (!quota.reserveCopy(claim, job.sizeBytes(), name)) return false;
            job = mapper.job(claim).orElse(null);
            if (job == null) return false;
        }
        String original = job.copyName();
        if (!job.sourceReleased()) {
            store.copyVerified(job.objectName(), job.copyName());
            if (mapper.switchCopy(claim) != 1) return false;
            original = job.objectName();
        }
        store.delete(original);
        return mapper.releaseCopy(claim, job.sizeBytes() / 2) == 1;
    }

    private double verify(String name, long declared) {
        long size = store.size(name);
        if (size > VideoUploadService.MAX_BYTES) throw new Mp4Inspection.Rejected("TOO_LARGE");
        if (size != declared) throw new Mp4Inspection.Rejected("UNREADABLE");
        return inspection.duration(store.signForInspection(name).url(), size);
    }

    private void reject(Claim claim, VideoMapper.Job job, Mp4Inspection.Rejected invalid) {
        String reason = invalid.getMessage();
        if (mapper.markRejected(claim, reason) == 1) deleteRejected(claim, job, reason);
    }

    private void deleteRejected(Claim claim, VideoMapper.Job job, String reason) {
        store.delete(job.objectName());
        if (job.copyName() != null) store.delete(job.copyName());
        mapper.rejectUpload(claim, reason);
    }

    private void publish(Claim claim, VideoMapper.Job job) {
        String name = job.objectName();
        try {
            double seconds = verify(name, job.sizeBytes());
            String url = store.signForInspection(name).url();
            String image = inspection.thumbnail(url, name, seconds);
            var now = clock.instant();
            mapper.publishUpload(claim, (int) seconds, image, now, StudioVideoService.cutoff(now));
        } catch (VideoStore.MissingObject missing) {
            mapper.rejectUpload(claim, "UPLOAD_MISSING");
        } catch (Mp4Inspection.Rejected invalid) {
            reject(claim, job, invalid);
        }
    }
}
