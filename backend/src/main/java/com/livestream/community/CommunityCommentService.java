package com.livestream.community;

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
class CommunityCommentService {
    CommunityCommentService(CommunityCommentMapper mapper, CommunityPostMapper posts,
                            ChatRestrictionService restrictions, TransactionTemplate tx) {}

    CommentPage list(long postId, Long memberId, CommentQuery query) {
        throw new UnsupportedOperationException("not implemented");
    }

    VisibleComment get(long postId, Long memberId, long commentId) {
        throw new UnsupportedOperationException("not implemented");
    }

    CreatedComment create(long postId, long memberId, CreateComment input) {
        throw new UnsupportedOperationException("not implemented");
    }

    void edit(long postId, long memberId, EditComment input) {
        throw new UnsupportedOperationException("not implemented");
    }

    void delete(long postId, long memberId, long commentId) {
        throw new UnsupportedOperationException("not implemented");
    }
}
