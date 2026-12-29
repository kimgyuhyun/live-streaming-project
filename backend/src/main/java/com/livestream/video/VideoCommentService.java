package com.livestream.video;

import com.livestream.chat.ChatRestrictionService;
import java.time.Instant;
import java.util.List;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

record CommentQuery(Long parentId, String cursor) {}
record CreateComment(String body, Long parentId, String requestKey) {}
record EditComment(long commentId, String body, long version) {}
record CreatedComment(long id) {}
record CommentPage(List<CommentItem> items, String nextCursor, boolean canWrite, String restrictionMessage) {}
sealed interface CommentItem permits VisibleComment, DeletedComment {}
record VisibleComment(long id, String nickname, String body, Instant createdAt, Instant editedAt, long version,
                      boolean canEdit, boolean canDelete, boolean hasReplies, boolean deleted) implements CommentItem {}
record DeletedComment(long id, boolean deleted, boolean hasReplies) implements CommentItem {}

@Service
class VideoCommentService {
    VideoCommentService(VideoCommentMapper mapper, VideoMapper videos, ChatRestrictionService restrictions,
                        TransactionTemplate tx) {}

    CommentPage list(long videoId, Long memberId, CommentQuery query) {
        throw new UnsupportedOperationException("not implemented");
    }

    VisibleComment get(long videoId, Long memberId, long commentId) {
        throw new UnsupportedOperationException("not implemented");
    }

    CreatedComment create(long videoId, long memberId, CreateComment command) {
        throw new UnsupportedOperationException("not implemented");
    }

    void edit(long videoId, long memberId, EditComment command) {
        throw new UnsupportedOperationException("not implemented");
    }

    void delete(long videoId, long memberId, long commentId) {
        throw new UnsupportedOperationException("not implemented");
    }
}
