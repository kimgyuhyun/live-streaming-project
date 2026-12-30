package com.livestream.community;

import java.time.Instant;
import java.util.List;
import org.apache.ibatis.annotations.Mapper;

@Mapper
interface CommunityPostMapper {
    record LockedPost(long channelId, long version) {}
    record Request(String resultCode, String fingerprint, Long postId) {}
    record News(long id, long channelId, String channelName, Instant createdAt, String body,
                long likeCount, long commentCount) {}

    List<PostItem> list(long channelId, PostCursor cursor, Long viewerId, Long managerId);
    PostItem detail(long id, Long viewerId, Long managerId);
    List<News> following(long memberId);

    Instant now();
    Long lockMember(long memberId);
    List<Long> lockWriteHistory(long memberId, String key);
    LockedPost lockPost(long id, Long ownerId);
    Long channel(long memberId);
    int successes(long memberId, Instant at);
    void expire(long memberId, String key, Instant at);
    void claim(long memberId, String key, String fingerprint, Instant at);
    Request prior(long memberId, String key);
    int deny(long memberId, String key);
    long nextId();
    void insert(long id, long channelId, String body, Instant at);
    int update(long memberId, EditPost input, Instant at);
    int liked(long id, long memberId);
    void addLike(long id, long memberId);
    int removeLike(long id, long memberId);
    void detach(long id, Instant at);
    void detachComments(long id, Instant at);
    void removeCommentRequests(long id);
    void removeLikes(long id);
    void removeReplies(long id);
    void removeRoots(long id);
    int clearTimes(Instant at);
    int purgeExpired(Instant at);
    int recordSuccess(long memberId, long postId, String requestKey, Instant at);
    int countLike(long id, int delta);
    int deletePost(long id, long memberId);
}
