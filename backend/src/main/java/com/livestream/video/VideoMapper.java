package com.livestream.video;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

@Mapper
interface VideoMapper {
    record RetainedFile(Long broadcastId, String objectName, String imageName) {}
    List<RetainedFile> retainedFiles();
    record Recording(long broadcastId, long channelId, Instant endedAt, Instant recordingStartedAt,
                     Instant recordingStoppedAt) {}
    List<Recording> pendingRecordings();
    Optional<Recording> recording(long broadcastId);
    int begin(long broadcastId, String objectName, Instant now);
    int stopped(long broadcastId, Instant now);
    int finish(long broadcastId);
    int clearTags(long broadcastId);
    int copyTags(long broadcastId);

    record Job(long id, long broadcastId, String objectName, int attempts, Instant recordedFrom,
               Instant startedAt, Instant endedAt) {}
    Optional<Long> next(Instant now);
    int acquire(Claim claim, Instant now);
    int expire(long id, Instant now);
    int renew(Claim claim, Instant now, Instant until);
    Optional<Job> job(Claim claim);
    int stamp(Claim claim, Instant recordedFrom, int clipped);
    int ready(Claim claim, Ready result, Instant now);
    record Ready(int durationSeconds, long bytes, String imageName, int partial) {}
    int fail(Claim claim, String reason, Instant nextAttemptAt);
    Integer lockOwned(Claim claim);
    int deleteShort(Claim claim);

    record Row(long id, long channelId, String channelName, String profileImage, String title, VideoKind kind,
               Integer durationSeconds, long views, Instant publishedAt, String tags, String imageName,
               boolean partial, Long liveViewers, Long categoryId, String categoryName, String objectName) {}
    List<Row> channel(long channelId, int offset);
    Optional<Row> detail(long videoId, @Param("memberId") Long memberId);
}
