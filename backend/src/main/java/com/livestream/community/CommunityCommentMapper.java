package com.livestream.community;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import org.apache.ibatis.annotations.Mapper;

@Mapper
interface CommunityCommentMapper {
    record Access(long channelId, long ownerId) {}
    record Row(long id, long memberId, String nickname, String body, Instant createdAt, Instant editedAt,
               long version, boolean hasReplies, boolean deleted) {}
    record Result(long memberId, long postId, Instant processedAt, String requestKey, String fingerprint,
                  String resultCode, Long commentId, OffsetDateTime restrictionEnd) {}

    Optional<Access> findAccess(long postId);
    Optional<Boolean> findParentDeleted(long postId, long parentId);
    List<Row> list(long postId, Long parentId, CommunityCommentCursor cursor);
    Optional<Row> find(long postId, long commentId);
    Optional<Long> findVersion(long postId, long memberId, long commentId);
    Optional<Boolean> findDeletable(long postId, long memberId, long commentId);

    List<Long> lockHistory(long memberId, String key);
    int countSuccesses(long memberId, Instant now);
    void expire(long memberId, String key, Instant now);
    void claim(Result result);
    Optional<Result> findResult(long memberId, String key);
    int complete(Result result);
    void recordEdit(long memberId, long postId, Instant now);

    long nextId();
    void insert(long id, long postId, long memberId, CreateComment input, Instant now);
    int edit(long postId, long memberId, EditComment input, Instant now);
    int delete(long postId, long commentId, Instant now);
    int countComment(long postId, int delta);
}
