package com.livestream.community;

import java.time.Instant;
import java.util.List;
import org.apache.ibatis.annotations.Mapper;

@Mapper
interface CommunityPostMapper {
    Instant now();
    int recordSuccess(long memberId, long postId, String requestKey, Instant at);
    int countLike(long id, int delta);
    int deletePost(long id, long memberId);
}
