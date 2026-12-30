package com.livestream.community;

import static com.livestream.common.error.ErrorCode.*;

import com.livestream.chat.ActiveRestriction;
import com.livestream.chat.ChatRestrictionService;
import com.livestream.common.error.BusinessException;
import com.livestream.common.error.ErrorCode;
import com.livestream.common.text.MessageText;
import com.livestream.community.CommunityCommentMapper.Access;
import com.livestream.community.CommunityCommentMapper.Result;
import com.livestream.community.CommunityCommentMapper.Row;
import com.livestream.video.InvalidCommentException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.function.Supplier;
import org.springframework.dao.DataAccessException;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.TransactionException;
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
    private static final int PAGE_SIZE = 20;
    private static final int MAX_CHANGES_PER_MINUTE = 5;
    private final CommunityCommentMapper mapper;
    private final CommunityPostMapper posts;
    private final ChatRestrictionService restrictions;
    private final TransactionTemplate tx;

    CommunityCommentService(CommunityCommentMapper mapper, CommunityPostMapper posts,
                            ChatRestrictionService restrictions, TransactionTemplate tx) {
        this.mapper = mapper;
        this.posts = posts;
        this.restrictions = restrictions;
        this.tx = tx;
    }

    private record Viewer(Long memberId, long ownerId, String notice) {
        boolean writable() {
            return memberId != null && notice == null;
        }

        VisibleComment visible(Row row) {
            boolean author = memberId != null && memberId == row.memberId();
            boolean owner = memberId != null && memberId == ownerId;
            return new VisibleComment(row.id(), row.nickname(), row.body(), row.createdAt(), row.editedAt(),
                    row.version(), author && writable(), author || owner, row.hasReplies(), false);
        }

        CommentItem item(Row row) {
            return row.deleted() ? new DeletedComment(row.id(), true, true) : visible(row);
        }
    }

    CommentPage list(long postId, Long memberId, CommentQuery query) {
        return database(() -> {
            var viewer = viewer(postId, memberId);
            var cursor = CommunityCommentCursor.parse(postId, query);
            Long parent = query.parentId();
            boolean parentDeleted = parent != null && mapper.findParentDeleted(postId, parent)
                    .orElseThrow(() -> new BusinessException(COMMUNITY_COMMENT_NOT_FOUND));
            var rows = mapper.list(postId, parent, cursor);
            String next = null;
            if (rows.size() > PAGE_SIZE) {
                Row last = rows.get(PAGE_SIZE - 1);
                next = new CommunityCommentCursor(last.createdAt(), last.id()).encode(postId, parent);
            }
            var items = rows.stream().limit(PAGE_SIZE).map(viewer::item).toList();
            return new CommentPage(items, next, viewer.writable() && !parentDeleted, viewer.notice());
        });
    }

    VisibleComment get(long postId, Long memberId, long commentId) {
        return database(() -> {
            var viewer = viewer(postId, memberId);
            return mapper.find(postId, commentId).map(viewer::visible)
                    .orElseThrow(() -> new BusinessException(COMMUNITY_COMMENT_NOT_FOUND));
        });
    }

    private Viewer viewer(long postId, Long memberId) {
        Access access = mapper.findAccess(postId).orElseThrow(() -> new BusinessException(COMMUNITY_POST_NOT_FOUND));
        String notice = null;
        if (memberId != null) {
            try {
                notice = restrictions.findActive(access.channelId(), memberId).map(ActiveRestriction::message).orElse(null);
            } catch (DataAccessException unavailable) {
                // 제한 정보만 없으면 글은 읽되 작성과 수정은 막는다.
                notice = SERVICE_UNAVAILABLE.getMessage();
            }
        }
        return new Viewer(memberId, access.ownerId(), notice);
    }

    private long lockPost(long postId) {
        var post = posts.lockPost(postId, null);
        if (post == null) throw new BusinessException(COMMUNITY_POST_NOT_FOUND);
        return post.channelId();
    }

    CreatedComment create(long postId, long memberId, CreateComment command) {
        String key = command.requestKey();
        if (key == null || !key.matches("[0-9a-fA-F]{8}(-[0-9a-fA-F]{4}){3}-[0-9a-fA-F]{12}")) {
            throw new BusinessException(INVALID_INPUT);
        }
        var input = new CreateComment(body(command.body()), command.parentId(), key.toLowerCase(Locale.ROOT));
        Result result = database(() -> tx.execute(status -> register(postId, memberId, input)));
        // 저장할 거절은 먼저 확정한 다음 HTTP 오류로 바꾼다.
        if (result.commentId() != null) return new CreatedComment(result.commentId());
        if (result.resultCode().equals(CHANNEL_RESTRICTED.name())) {
            throw new ActiveRestriction(memberId, result.restrictionEnd()).rejection();
        }
        throw new BusinessException(ErrorCode.valueOf(result.resultCode()));
    }

    private Result register(long postId, long memberId, CreateComment input) {
        String fingerprint = fingerprint(postId, input);
        posts.lockMember(memberId);
        long channelId = lockPost(postId);
        mapper.lockHistory(memberId, input.requestKey());
        Instant now = posts.now();
        mapper.expire(memberId, input.requestKey(), now);
        try {
            mapper.claim(new Result(memberId, postId, now, input.requestKey(), fingerprint, null, null, null));
        } catch (DuplicateKeyException duplicate) {
            var prior = mapper.findResult(memberId, input.requestKey())
                    .orElseThrow(() -> new BusinessException(SERVICE_UNAVAILABLE));
            if (!prior.fingerprint().equals(fingerprint)) throw new BusinessException(COMMUNITY_COMMENT_KEY_REUSED);
            return prior;
        }

        ErrorCode denied = null;
        ActiveRestriction restriction = null;
        if (input.parentId() != null) {
            var parentDeleted = mapper.findParentDeleted(postId, input.parentId());
            if (parentDeleted.isEmpty()) denied = COMMUNITY_COMMENT_NOT_FOUND;
            else if (parentDeleted.get()) denied = COMMUNITY_COMMENT_PARENT_DELETED;
        }
        if (denied == null) {
            restriction = restrictions.findActive(channelId, memberId).orElse(null);
            if (restriction != null) denied = CHANNEL_RESTRICTED;
            else if (limited(memberId, now)) denied = COMMUNITY_COMMENT_RATE_LIMITED;
        }
        Long id = null;
        if (denied == null) {
            id = mapper.nextId();
            mapper.insert(id, postId, memberId, input, now);
            requireOne(mapper.countComment(postId, 1));
        }
        var result = new Result(memberId, postId, now, input.requestKey(), fingerprint,
                denied == null ? "CREATED" : denied.name(), id, restriction == null ? null : restriction.expiresAt());
        requireOne(mapper.complete(result));
        return result;
    }

    void edit(long postId, long memberId, EditComment command) {
        if (command.version() < 1) throw new BusinessException(INVALID_INPUT);
        var input = new EditComment(command.commentId(), body(command.body()), command.version());
        write(() -> {
            posts.lockMember(memberId);
            long channelId = lockPost(postId);
            long version = mapper.findVersion(postId, memberId, input.commentId())
                    .orElseThrow(() -> new BusinessException(COMMUNITY_COMMENT_NOT_FOUND));
            restrictions.requireNotRestricted(channelId, memberId);
            if (version != input.version()) throw new BusinessException(COMMUNITY_COMMENT_CONFLICT);
            mapper.lockHistory(memberId, null);
            Instant now = posts.now();
            if (limited(memberId, now)) throw new BusinessException(COMMUNITY_COMMENT_RATE_LIMITED);
            requireOne(mapper.edit(postId, memberId, input, now));
            mapper.recordEdit(memberId, postId, now);
        });
    }

    void delete(long postId, long memberId, long commentId) {
        write(() -> {
            lockPost(postId);
            boolean deleted = mapper.findDeletable(postId, memberId, commentId)
                    .orElseThrow(() -> new BusinessException(COMMUNITY_COMMENT_NOT_FOUND));
            if (deleted) return;
            requireOne(mapper.delete(postId, commentId, posts.now()));
            requireOne(mapper.countComment(postId, -1));
        });
    }

    private boolean limited(long memberId, Instant now) {
        return mapper.countSuccesses(memberId, now) >= MAX_CHANGES_PER_MINUTE;
    }

    private static void requireOne(int rows) {
        if (rows != 1) throw new BusinessException(SERVICE_UNAVAILABLE);
    }

    private static String body(String raw) {
        String value = raw == null ? "" : raw.replace("\r\n", "\n").replace('\r', '\n');
        int start = 0;
        int end = value.length();
        while (start < end && space(value.charAt(start))) start++;
        while (end > start && space(value.charAt(end - 1))) end--;
        String text = value.substring(start, end);
        if (text.isEmpty()) throw new InvalidCommentException("본문을 입력해 주세요");
        if (MessageText.visibleLength(text) > 500) throw new InvalidCommentException("500자까지 입력할 수 있습니다");
        if (text.getBytes(StandardCharsets.UTF_8).length > 4000) {
            throw new InvalidCommentException("4,000바이트까지 입력할 수 있습니다");
        }
        return text;
    }

    private static boolean space(char c) {
        return Character.isWhitespace(c) || Character.isSpaceChar(c);
    }

    private static String fingerprint(long postId, CreateComment input) {
        String value = "POST /api/posts/" + postId + "/comments\n" + input.parentId() + "\n" + input.body();
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(value.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException(impossible);
        }
    }

    private void write(Runnable work) {
        database(() -> tx.execute(status -> {
            work.run();
            return null;
        }));
    }

    private static <T> T database(Supplier<T> work) {
        try {
            return work.get();
        } catch (DataAccessException | TransactionException unavailable) {
            throw new BusinessException(SERVICE_UNAVAILABLE);
        }
    }
}
