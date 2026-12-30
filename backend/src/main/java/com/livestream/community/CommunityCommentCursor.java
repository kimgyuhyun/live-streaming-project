package com.livestream.community;

import java.time.Instant;

record CommunityCommentCursor(Instant createdAt, long id) {
    String encode(long postId, Long parentId) {
        throw new UnsupportedOperationException("not implemented");
    }

    static CommunityCommentCursor parse(long postId, CommentQuery query) {
        throw new UnsupportedOperationException("not implemented");
    }
}
