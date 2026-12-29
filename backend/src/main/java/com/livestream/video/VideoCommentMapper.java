package com.livestream.video;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import org.apache.ibatis.annotations.Mapper;

@Mapper
interface VideoCommentMapper {
    record Access(long channelId, long ownerId, boolean published) {}
    record Row(long id, long memberId, String nickname, String body, Instant createdAt, Instant editedAt,
               long version, boolean hasReplies, boolean deleted) {}
    record Result(long memberId, long videoId, Instant processedAt, String requestKey, String fingerprint,
                  String resultCode, Long commentId, OffsetDateTime restrictionEnd) {}

    Optional<Long> lockVideo(long videoId);
    Optional<Access> findAccess(long videoId, Long memberId);
    Optional<Boolean> findParentDeleted(long videoId, long parentId);
    List<Row> list(long videoId, Long memberId, Long parentId, CommentCursor cursor);
    Optional<Row> find(long videoId, Long memberId, long commentId);
    Optional<Long> findVersion(long videoId, long memberId, long commentId);

    Instant now();
    int insertComment(long videoId, Long parentId, long memberId, String body, Instant now);
    long currentId();
    int edit(long videoId, long memberId, EditComment edit, Instant now);
    int delete(long videoId, long memberId, long commentId);

    int countSuccesses(long memberId, Instant now);
    void recordEdit(long memberId, long videoId, Instant now);
    void expire(long memberId, String key, Instant now);
    Optional<Result> findResult(long memberId, String key);
    void claim(Result result);
    int complete(Result result);

    int purgeExpired(Instant now);
    void detachRecent(long videoId, Instant now);
    void deleteRequests(long videoId);
    void deleteReplies(long videoId);
    void deleteRoots(long videoId);
}
