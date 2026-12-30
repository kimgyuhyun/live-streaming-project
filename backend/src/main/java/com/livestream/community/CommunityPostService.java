package com.livestream.community;

import static com.livestream.common.error.ErrorCode.*;

import com.livestream.common.error.BusinessException;
import com.livestream.common.text.MessageText;
import com.livestream.member.Role;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.text.BreakIterator;
import java.util.HexFormat;
import java.util.Locale;
import java.util.UUID;
import java.util.function.Supplier;
import org.springframework.dao.DataAccessException;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.transaction.TransactionException;
import com.livestream.chat.ChatRestrictionService;
import java.time.Instant;
import java.util.List;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

record PostActor(long id, Role role) {}
record PostItem(long id, long channelId, String channelName, String body,
                Instant createdAt, Instant editedAt, long version,
                long likeCount, long commentCount, boolean liked,
                boolean canEdit, boolean canDelete) {}
record PostPage(List<PostItem> items, String nextCursor) {}
record FollowingPost(long id, long channelId, String channelName, Instant createdAt,
                     String preview, long likeCount, long commentCount) {}
record FollowingPosts(List<FollowingPost> items) {}
record CreatePost(String body, String requestKey) {}
record EditPost(long id, String body, long version) {}
record CreatedPost(long id) {}

@Service
class CommunityPostService {
    private static final int MAX_WRITES = 5;
    private final CommunityPostMapper mapper;
    private final ChatRestrictionService restrictions;
    private final TransactionTemplate tx;

    CommunityPostService(CommunityPostMapper mapper, ChatRestrictionService restrictions, TransactionTemplate tx) {
        this.mapper = mapper;
        this.restrictions = restrictions;
        this.tx = tx;
    }

    PostPage list(long channelId, String cursor, PostActor viewer) {
        var position = PostCursor.parse(channelId, cursor);
        var items = database(() -> mapper.list(channelId, position, viewer == null ? null : viewer.id(), manager(viewer)));
        if (items.size() <= 20) return new PostPage(items, null);
        PostItem last = items.get(19);
        return new PostPage(items.subList(0, 20), new PostCursor(last.createdAt(), last.id()).encode(channelId));
    }

    PostItem detail(long id, PostActor viewer) {
        var item = database(() -> mapper.detail(id, viewer == null ? null : viewer.id(), manager(viewer)));
        if (item == null) throw new BusinessException(COMMUNITY_POST_NOT_FOUND);
        return item;
    }

    private Long manager(PostActor viewer) {
        return viewer != null && viewer.role() == Role.STREAMER ? viewer.id() : null;
    }

    FollowingPosts following(long memberId) {
        var rows = database(() -> mapper.following(memberId));
        return new FollowingPosts(rows.stream().map(row -> new FollowingPost(row.id(), row.channelId(),
                row.channelName(), row.createdAt(), preview(row.body()), row.likeCount(), row.commentCount())).toList());
    }

    private String preview(String body) {
        BreakIterator chars = BreakIterator.getCharacterInstance(Locale.ROOT);
        chars.setText(body);
        int end = chars.next(120);
        return end == BreakIterator.DONE ? body : body.substring(0, end);
    }

    CreatedPost create(PostActor author, CreatePost input) {
        requireStreamer(author);
        String body = normalize(input.body());
        String key = key(input.requestKey());
        String fingerprint = fingerprint(body);
        // 횟수 초과도 등록 결과로 확정한 다음에 429를 보낸다.
        CreatedPost result = database(() -> tx.execute(status -> {
            mapper.lockMember(author.id());
            Long channel = mapper.channel(author.id());
            if (channel == null) throw new BusinessException(COMMUNITY_POST_NOT_FOUND);
            mapper.lockWriteHistory(author.id(), key);
            Instant at = mapper.now();
            mapper.expire(author.id(), key, at);
            try {
                mapper.claim(author.id(), key, fingerprint, at);
            } catch (DuplicateKeyException duplicate) {
                var prior = mapper.prior(author.id(), key);
                if ("DELETED".equals(prior.resultCode())) throw new BusinessException(COMMUNITY_POST_NOT_FOUND);
                if (!fingerprint.equals(prior.fingerprint())) throw new BusinessException(COMMUNITY_POST_KEY_REUSED);
                return prior.postId() == null ? null : new CreatedPost(prior.postId());
            }
            if (mapper.successes(author.id(), at) >= MAX_WRITES) {
                requireOne(mapper.deny(author.id(), key));
                return null;
            }
            long id = mapper.nextId();
            mapper.insert(id, channel, body, at);
            requireOne(mapper.recordSuccess(author.id(), id, key, at));
            return new CreatedPost(id);
        }));
        if (result == null) throw new BusinessException(COMMUNITY_POST_RATE_LIMITED);
        return result;
    }

    void edit(PostActor author, EditPost input) {
        requireStreamer(author);
        var edit = new EditPost(input.id(), normalize(input.body()), input.version());
        write(() -> {
            mapper.lockMember(author.id());
            var post = lock(edit.id(), author.id());
            if (post.version() != edit.version()) throw new BusinessException(COMMUNITY_POST_CONFLICT);
            mapper.lockWriteHistory(author.id(), null);
            Instant at = mapper.now();
            if (mapper.successes(author.id(), at) >= MAX_WRITES) throw new BusinessException(COMMUNITY_POST_RATE_LIMITED);
            if (mapper.update(author.id(), edit, at) != 1) throw new BusinessException(COMMUNITY_POST_CONFLICT);
            requireOne(mapper.recordSuccess(author.id(), edit.id(), null, at));
        });
    }

    void delete(PostActor author, long id) {
        requireStreamer(author);
        write(() -> {
            lock(id, author.id());
            Instant at = mapper.now();
            mapper.detach(id, at);
            mapper.detachComments(id, at);
            mapper.removeCommentRequests(id);
            mapper.removeLikes(id);
            mapper.removeReplies(id);
            mapper.removeRoots(id);
            requireOne(mapper.deletePost(id, author.id()));
        });
    }

    void like(long memberId, long id) {
        write(() -> {
            var post = lock(id, null);
            if (mapper.liked(id, memberId) != 0) return;
            restrictions.requireNotRestricted(post.channelId(), memberId);
            mapper.addLike(id, memberId);
            requireOne(mapper.countLike(id, 1));
        });
    }

    void unlike(long memberId, long id) {
        write(() -> {
            lock(id, null);
            if (mapper.removeLike(id, memberId) == 1) requireOne(mapper.countLike(id, -1));
        });
    }

    private CommunityPostMapper.LockedPost lock(long id, Long ownerId) {
        var post = mapper.lockPost(id, ownerId);
        if (post == null) throw new BusinessException(COMMUNITY_POST_NOT_FOUND);
        return post;
    }

    private void requireStreamer(PostActor author) {
        if (manager(author) == null) throw new BusinessException(FORBIDDEN);
    }

    private void requireOne(int rows) {
        if (rows != 1) throw new BusinessException(SERVICE_UNAVAILABLE);
    }

    private void write(Runnable operation) {
        database(() -> tx.execute(status -> {
            operation.run();
            return null;
        }));
    }

    private <T> T database(Supplier<T> operation) {
        try {
            return operation.get();
        } catch (DataAccessException | TransactionException unavailable) {
            throw new BusinessException(SERVICE_UNAVAILABLE);
        }
    }

    private String key(String value) {
        if (value == null || value.length() != 36) throw new BusinessException(INVALID_INPUT);
        try {
            String key = UUID.fromString(value).toString();
            if (!key.equalsIgnoreCase(value)) throw new BusinessException(INVALID_INPUT);
            return key;
        } catch (IllegalArgumentException invalid) {
            throw new BusinessException(INVALID_INPUT);
        }
    }

    private String normalize(String raw) {
        String body = raw == null ? "" : raw.replace("\r\n", "\n").replace('\r', '\n');
        int start = 0;
        int end = body.length();
        while (start < end && space(body.charAt(start))) start++;
        while (end > start && space(body.charAt(end - 1))) end--;
        String text = body.substring(start, end);
        if (text.isEmpty() || MessageText.visibleLength(text) > 2000) throw new BusinessException(INVALID_INPUT);
        return text;
    }

    private boolean space(char ch) {
        return Character.isWhitespace(ch) || Character.isSpaceChar(ch);
    }

    private String fingerprint(String body) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(("POST /api/studio/posts\n" + body).getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException(impossible);
        }
    }
}
