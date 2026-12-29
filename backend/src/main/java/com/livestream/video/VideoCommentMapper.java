package com.livestream.video;

import java.time.Instant;
import org.apache.ibatis.annotations.Mapper;

@Mapper
interface VideoCommentMapper {
    Instant now();
    int insertComment(long videoId, Long parentId, long memberId, String body, Instant now);
    int countSuccesses(long memberId, Instant now);
    int purgeExpired(Instant now);
}
