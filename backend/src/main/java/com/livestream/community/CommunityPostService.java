package com.livestream.community;

import com.livestream.member.Role;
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
    CommunityPostService(CommunityPostMapper mapper, ChatRestrictionService restrictions, TransactionTemplate tx) {}
    PostPage list(long channelId, String cursor, PostActor viewer) { throw new UnsupportedOperationException("not implemented"); }
    PostItem detail(long id, PostActor viewer) { throw new UnsupportedOperationException("not implemented"); }
    FollowingPosts following(long memberId) { throw new UnsupportedOperationException("not implemented"); }
    CreatedPost create(PostActor author, CreatePost input) { throw new UnsupportedOperationException("not implemented"); }
    void edit(PostActor author, EditPost input) { throw new UnsupportedOperationException("not implemented"); }
    void delete(PostActor author, long id) { throw new UnsupportedOperationException("not implemented"); }
    void like(long memberId, long id) { throw new UnsupportedOperationException("not implemented"); }
    void unlike(long memberId, long id) { throw new UnsupportedOperationException("not implemented"); }
}
