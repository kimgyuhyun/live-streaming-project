package com.livestream.chat;

import java.util.Optional;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

@Mapper
interface ChatSettingsMapper {
    Optional<ChatSettings> findByChannelId(long channelId);

    long lockChannel(long channelId);

    void saveAudience(@Param("channelId") long channelId, @Param("audience") Audience audience);

    void saveSlowMode(@Param("channelId") long channelId, @Param("enabled") boolean enabled,
                      @Param("seconds") int seconds);
}
