package com.livestream.chat;

import java.util.List;
import java.util.Optional;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

// SQL은 resources/mapper/chat/ChatRestrictionMapper.xml
@Mapper
interface ChatRestrictionMapper {

    // 없으면 넣고 있으면 새 기간·사유로 덮는다
    int merge(@Param("channelId") long channelId, @Param("memberId") long memberId,
              @Param("duration") RestrictionDuration duration, @Param("reason") String reason);

    int hide(long channelId, long memberId);

    // 지운 행 수(1 또는 0)
    int delete(@Param("channelId") long channelId, @Param("memberId") long memberId);

    // 기간이 지난 행은 없는 것으로 본다
    Optional<ActiveRestriction> findActive(@Param("channelId") long channelId, @Param("memberId") long memberId);

    Optional<ChatRestrictionItem> findItem(@Param("channelId") long channelId, @Param("memberId") long memberId);

    // 최근에 막은 순. 기간이 지난 행은 뺀다
    List<ChatRestrictionItem> findActiveItems(@Param("channelId") long channelId, @Param("nickname") String nickname,
                                              @Param("offset") int offset, @Param("limit") int limit);
}
