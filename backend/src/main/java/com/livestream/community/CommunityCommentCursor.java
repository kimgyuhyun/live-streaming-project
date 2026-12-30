package com.livestream.community;

import com.livestream.common.error.BusinessException;
import com.livestream.common.error.ErrorCode;
import java.time.DateTimeException;
import java.time.Instant;

record CommunityCommentCursor(Instant createdAt, long id) {
    private static final Instant MAX = Instant.parse("9999-12-31T23:59:59.999999Z");

    String encode(long postId, Long parentId) {
        return "comment/" + postId + "/" + (parentId == null ? 0 : parentId) + "/" + createdAt + "/" + id;
    }

    static CommunityCommentCursor parse(long postId, CommentQuery query) {
        if (query.cursor() == null) return null;
        String[] parts = query.cursor().split("/", -1);
        if (parts.length != 5) throw new BusinessException(ErrorCode.INVALID_INPUT);
        try {
            var cursor = new CommunityCommentCursor(Instant.parse(parts[3]), Long.parseLong(parts[4]));
            if (cursor.id() <= 0 || !cursor.encode(postId, query.parentId()).equals(query.cursor())
                    || cursor.createdAt().isBefore(Instant.EPOCH) || cursor.createdAt().isAfter(MAX)) {
                throw new BusinessException(ErrorCode.INVALID_INPUT);
            }
            return cursor;
        } catch (NumberFormatException | DateTimeException invalid) {
            throw new BusinessException(ErrorCode.INVALID_INPUT);
        }
    }
}
