package com.livestream.video;

import static com.livestream.common.error.ErrorCode.*;

import com.livestream.chat.ActiveRestriction;
import com.livestream.chat.ChatRestrictionService;
import com.livestream.common.error.BusinessException;
import com.livestream.common.error.ErrorCode;
import com.livestream.common.text.MessageText;
import com.livestream.video.VideoCommentMapper.Access;
import com.livestream.video.VideoCommentMapper.Result;
import com.livestream.video.VideoCommentMapper.Row;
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
class VideoCommentService {
    private static final int PAGE_SIZE = 20;
    private static final int MAX_CHANGES_PER_MINUTE = 5;
    private final VideoCommentMapper mapper;
    private final VideoMapper videos;
    private final ChatRestrictionService restrictions;
    private final TransactionTemplate tx;

    VideoCommentService(VideoCommentMapper mapper, VideoMapper videos, ChatRestrictionService restrictions,
                        TransactionTemplate tx) {
        this.mapper = mapper;
        this.videos = videos;
        this.restrictions = restrictions;
        this.tx = tx;
    }

    private record Viewer(Long memberId, Access access, String notice) {
        boolean writable() {
            return memberId != null && access.published() && notice == null;
        }

        VisibleComment visible(Row row) {
            boolean author = memberId != null && memberId == row.memberId();
            boolean owner = memberId != null && memberId == access.ownerId();
            return new VisibleComment(row.id(), row.nickname(), row.body(), row.createdAt(), row.editedAt(),
                    row.version(), author && writable(), author || owner, row.hasReplies(), false);
        }

        CommentItem item(Row row) {
            return row.deleted() ? new DeletedComment(row.id(), true, true) : visible(row);
        }
    }

    CommentPage list(long videoId, Long memberId, CommentQuery query) {
        return database(() -> {
            var viewer = viewer(videoId, memberId);
            var cursor = CommentCursor.parse(videoId, query);
            Long parent = query.parentId();
            boolean deleted = parent != null && mapper.findParentDeleted(videoId, parent)
                    .orElseThrow(() -> new BusinessException(VIDEO_COMMENT_NOT_FOUND));
            var rows = mapper.list(videoId, memberId, parent, cursor);
            String next = null;
            if (rows.size() > PAGE_SIZE) {
                Row last = rows.get(PAGE_SIZE - 1);
                next = new CommentCursor(last.createdAt(), last.id()).encode(videoId, parent);
            }
            var items = rows.stream().limit(PAGE_SIZE).map(viewer::item).toList();
            return new CommentPage(items, next, viewer.writable() && !deleted, viewer.notice());
        });
    }

    VisibleComment get(long videoId, Long memberId, long commentId) {
        return database(() -> {
            var viewer = viewer(videoId, memberId);
            return mapper.find(videoId, memberId, commentId).map(viewer::visible)
                    .orElseThrow(() -> new BusinessException(VIDEO_COMMENT_NOT_FOUND));
        });
    }

    private Viewer viewer(long videoId, Long memberId) {
        Access access = access(videoId, memberId);
        String notice = null;
        if (memberId != null && access.published()) {
            try {
                notice = restrictions.findActive(access.channelId(), memberId).map(ActiveRestriction::message).orElse(null);
            } catch (DataAccessException unavailable) {
                // 제한 정보만 없으면 글은 읽되 작성과 수정은 막는다.
                notice = SERVICE_UNAVAILABLE.getMessage();
            }
        }
        return new Viewer(memberId, access, notice);
    }

    private Access access(long videoId, Long memberId) {
        return mapper.findAccess(videoId, memberId).orElseThrow(() -> new BusinessException(VIDEO_NOT_FOUND));
    }

    private void lockVideo(long videoId) {
        mapper.lockVideo(videoId).orElseThrow(() -> new BusinessException(VIDEO_NOT_FOUND));
    }

    private Access writable(long videoId, long memberId) {
        videos.lockMember(memberId);
        lockVideo(videoId);
        Access access = access(videoId, memberId);
        if (!access.published()) throw new BusinessException(VIDEO_COMMENT_CLOSED);
        return access;
    }

    CreatedComment create(long videoId, long memberId, CreateComment command) {
        String key = command.requestKey();
        if (key == null || !key.matches("[0-9a-fA-F]{8}(-[0-9a-fA-F]{4}){3}-[0-9a-fA-F]{12}")) {
            throw new BusinessException(INVALID_INPUT);
        }
        var input = new CreateComment(body(command.body()), command.parentId(), key.toLowerCase(Locale.ROOT));
        var fingerprint = fingerprint(videoId, input);
        Result result = database(() -> tx.execute(status -> register(videoId, memberId, input, fingerprint)));
        // 저장할 거절은 먼저 확정한 다음 HTTP 오류로 바꾼다.
        if (result.commentId() != null) return new CreatedComment(result.commentId());
        if (result.resultCode().equals(CHANNEL_RESTRICTED.name())) {
            throw new ActiveRestriction(memberId, result.restrictionEnd()).rejection();
        }
        throw new BusinessException(ErrorCode.valueOf(result.resultCode()));
    }

    private Result register(long videoId, long memberId, CreateComment input, String fingerprint) {
        Access access = writable(videoId, memberId);
        Instant now = mapper.now();
        mapper.expire(memberId, input.requestKey(), now);
        try {
            mapper.claim(new Result(memberId, videoId, now, input.requestKey(), fingerprint, null, null, null));
        } catch (DuplicateKeyException duplicate) {
            var prior = mapper.findResult(memberId, input.requestKey())
                    .orElseThrow(() -> new BusinessException(SERVICE_UNAVAILABLE));
            if (!prior.fingerprint().equals(fingerprint)) throw new BusinessException(VIDEO_COMMENT_KEY_REUSED);
            return prior;
        }

        ErrorCode denied = null;
        ActiveRestriction restriction = null;
        if (input.parentId() != null) {
            var parent = mapper.findParentDeleted(videoId, input.parentId());
            if (parent.isEmpty()) denied = VIDEO_COMMENT_NOT_FOUND;
            else if (parent.get()) denied = VIDEO_COMMENT_PARENT_DELETED;
        }
        if (denied == null) {
            restriction = restrictions.findActive(access.channelId(), memberId).orElse(null);
            if (restriction != null) denied = CHANNEL_RESTRICTED;
            else if (mapper.countSuccesses(memberId, now) >= MAX_CHANGES_PER_MINUTE) denied = VIDEO_COMMENT_RATE_LIMITED;
        }
        Long id = null;
        if (denied == null) {
            mapper.insertComment(videoId, input.parentId(), memberId, input.body(), now);
            id = mapper.currentId();
        }
        var result = new Result(memberId, videoId, now, input.requestKey(), fingerprint,
                denied == null ? "CREATED" : denied.name(), id, restriction == null ? null : restriction.expiresAt());
        if (mapper.complete(result) != 1) throw new BusinessException(SERVICE_UNAVAILABLE);
        return result;
    }

    void edit(long videoId, long memberId, EditComment command) {
        if (command.version() < 1) throw new BusinessException(INVALID_INPUT);
        var input = new EditComment(command.commentId(), body(command.body()), command.version());
        database(() -> tx.execute(status -> {
            Access access = writable(videoId, memberId);
            long version = mapper.findVersion(videoId, memberId, input.commentId())
                    .orElseThrow(() -> new BusinessException(VIDEO_COMMENT_NOT_FOUND));
            restrictions.requireNotRestricted(access.channelId(), memberId);
            if (version != input.version()) throw new BusinessException(VIDEO_COMMENT_CONFLICT);
            Instant now = mapper.now();
            if (mapper.countSuccesses(memberId, now) >= MAX_CHANGES_PER_MINUTE) {
                throw new BusinessException(VIDEO_COMMENT_RATE_LIMITED);
            }
            if (mapper.edit(videoId, memberId, input, now) != 1) throw new BusinessException(VIDEO_COMMENT_CONFLICT);
            mapper.recordEdit(memberId, videoId, now);
            return null;
        }));
    }

    void delete(long videoId, long memberId, long commentId) {
        database(() -> tx.execute(status -> {
            lockVideo(videoId);
            access(videoId, memberId);
            if (mapper.delete(videoId, memberId, commentId) != 1) throw new BusinessException(VIDEO_COMMENT_NOT_FOUND);
            return null;
        }));
    }

    private static String body(String raw) {
        String value = raw == null ? "" : raw.replace("\r\n", "\n").replace('\r', '\n');
        int start = 0;
        int end = value.length();
        while (start < end && space(value.charAt(start))) start++;
        while (end > start && space(value.charAt(end - 1))) end--;
        String text = value.substring(start, end);
        if (!MessageText.hasVisibleText(text)) throw new InvalidCommentException("본문을 입력해 주세요");
        if (MessageText.visibleLength(text) > 500) throw new InvalidCommentException("500자까지 입력할 수 있습니다");
        if (text.getBytes(StandardCharsets.UTF_8).length > 4000) {
            throw new InvalidCommentException("4,000바이트까지 입력할 수 있습니다");
        }
        return text;
    }

    private static boolean space(char c) {
        return Character.isWhitespace(c) || Character.isSpaceChar(c);
    }

    private static String fingerprint(long videoId, CreateComment command) {
        String value = "POST /api/videos/" + videoId + "/comments\n" + command.parentId() + "\n" + command.body();
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(value.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException(impossible);
        }
    }

    private static <T> T database(Supplier<T> work) {
        try {
            return work.get();
        } catch (DataAccessException | TransactionException unavailable) {
            throw new BusinessException(SERVICE_UNAVAILABLE);
        }
    }
}
