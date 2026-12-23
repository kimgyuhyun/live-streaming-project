package com.livestream.chat;

import java.util.List;
import java.util.Optional;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

// SQL은 resources/mapper/chat/ChatBannedWordMapper.xml
@Mapper
interface ChatBannedWordMapper {

    // 최근에 등록한 순
    List<BannedWord> findByChannelId(long channelId);

    List<String> findNormalizedWords(long channelId);

    Optional<BannedWord> findByNormalizedWord(@Param("channelId") long channelId,
                                              @Param("normalizedWord") String normalizedWord);

    int count(long channelId);

    void insert(@Param("channelId") long channelId, @Param("word") String word,
                @Param("normalizedWord") String normalizedWord);

    // 다른 채널의 금칙어면 지우지 않는다. 지운 행 수(1 또는 0)
    int delete(@Param("channelId") long channelId, @Param("id") long id);
}
