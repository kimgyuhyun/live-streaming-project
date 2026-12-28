package com.livestream.video;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

@Mapper
interface VideoMapper {
    record StudioRow(long id, long channelId, String channelName, String profileImage, String title, VideoKind kind,
                     Integer durationSeconds, long views, Instant publishedAt, String tags, String imageName, boolean partial,
                     Long liveViewers, Long categoryId, String categoryName, String status, boolean isPublic,
                     String failureReason, boolean retryable, Instant createdAt, Instant processingBaseAt) {}
    List<StudioRow> studio(long memberId, int offset, Instant cutoff);
    record OwnedVideo(String status, boolean live) {}
    Optional<OwnedVideo> lockVideo(long memberId, long id);
    int edit(long id, VideoPatch patch, Instant now);
    int clearVideoTags(long id);
    int insertVideoTag(long id, int sortOrder, String name);
    int deleteVideo(long id, Instant now);
    int retry(long id, Instant cutoff, Instant now);

    String lockQuota(String kind);
    Long activeUpload(long channelId);
    long uploadBytes();
    int replaceUpload(long channelId, Instant now);
    int insertUpload(long channelId, UploadRequest request, String key, Instant now);
    long uploadId(String key);
    int completeUpload(long memberId, long id, Instant now);
    boolean ownsCompletedUpload(long memberId, long id);
    int expireUploads(Instant cutoff, Instant now);
    int markRejected(Claim claim, String reason);
    int rejectUpload(Claim claim, String reason);
    int reserveCopy(Claim claim, long bytes, String copyName);
    int switchCopy(@Param("claim") Claim claim);
    int releaseCopy(Claim claim, long bytes);
    int publishUpload(Claim claim, int seconds, String imageName, Instant now, Instant cutoff);
    int occupiedSlots();
    int begin(long broadcastId, String objectName, Instant now, boolean available);
    record Usage(long total, long deleting, long reserved) {}
    Usage usage(long id);
    record Victim(long id, long bytes) {}
    List<Victim> oldest();
    int evict(long id, Instant now);
    int saveImage(Claim claim, String imageName);
    int reserve(Claim claim, long bytes);
    int waitForSpace(Claim claim, Instant now);
    int releaseSource(long id);
    record Removal(long id, Long broadcastId, String objectName, String copyName, String imageName, int attempts) {}
    Optional<Removal> deletion(@Param("claim") Claim claim);
    Integer lockDeleting(@Param("claim") Claim claim);
    int remove(@Param("claim") Claim claim);
    int postponeDeletion(Claim claim, Instant nextAttemptAt);
    int failExpired(Instant cutoff);
    int failExpiredClaim(Claim claim, Instant cutoff);
    List<Removal> expiredFiles(Instant cutoff, Instant now);
    int releaseExpired(long id);
    record RetainedFile(Long broadcastId, String objectName, String copyName, String imageName, Long readyId) {}
    List<RetainedFile> retainedFiles();
    record Recording(long broadcastId, long channelId, Instant endedAt, Instant recordingStartedAt,
                     Instant recordingStoppedAt) {}
    List<Recording> pendingRecordings();
    Optional<Recording> recording(long broadcastId);
    int stopped(long broadcastId, Instant now);
    int finish(long broadcastId);
    int clearTags(long broadcastId);
    int copyTags(long broadcastId);

    record Job(long id, Long broadcastId, String objectName, long sizeBytes, String copyName, boolean sourceReleased, int attempts, Instant recordedFrom,
               Instant startedAt, Instant endedAt, String failureReason) {}
    Optional<Long> next(Instant now);
    Optional<Long> nextCancelledUpload(Instant now);
    int acquire(Claim claim, Instant now, Instant cutoff);
    int expire(long id, Instant now, Instant cutoff);
    int renew(Claim claim, Instant now, Instant until);
    Optional<Job> job(Claim claim);
    int stamp(Claim claim, Instant recordedFrom, int clipped);
    int ready(Claim claim, Ready result, Instant now, Instant cutoff);
    record Ready(int durationSeconds, long bytes, String imageName, int partial) {}
    int fail(Claim claim, String reason, Instant nextAttemptAt);
    Integer lockOwned(Claim claim);
    int deleteShort(Claim claim);

    Optional<Long> watchableOwner(long videoId, @Param("memberId") Long memberId);
    int addViews(long videoId, long delta);

    record Row(long id, long channelId, String channelName, String profileImage, String title, VideoKind kind,
               Integer durationSeconds, long views, Instant publishedAt, String tags, String imageName,
               boolean partial, Long liveViewers, Long categoryId, String categoryName, String objectName,
               Integer positionSeconds, Instant watchedAt) {}
    long lockMember(long memberId);
    Optional<Integer> watchableDuration(long videoId, long memberId);
    int savePosition(long memberId, long videoId, int seconds);
    int trimHistory(long memberId);
    List<Row> history(long memberId, int offset);
    int removeHistory(long memberId, long videoId);
    int clearHistory(long memberId);
    int deleteHistory(long videoId);

    List<Row> all(VideoFilter filter);
    List<Row> channel(long channelId, VideoSort sort, int offset);
    List<Row> following(long memberId, int offset);
    Optional<Row> detail(long videoId, @Param("memberId") Long memberId);
}
