package com.livestream.channel;

import java.util.List;
import java.util.Optional;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

// SQL은 resources/mapper/channel/ChannelMapper.xml
@Mapper
public interface ChannelMapper {

    // 생성된 id를 channel에 채운다. 같은 회원의 두 번째 채널은 uk_channel_member 위반
    void insert(Channel channel);

    // 채널이 없는 운영자마다 닉네임으로 채널을 만든다(OperatorChannelInitializer)
    void insertForOperatorsWithoutChannel();

    Optional<Channel> findById(long id);

    Optional<Channel> findByMemberId(long memberId);

    List<ChannelSearchItem> searchChannels(@Param("q") String q, @Param("offset") int offset);

    void update(@Param("id") long id, @Param("name") String name, @Param("description") String description);

    ReplaySetting replaySetting(long id);
    void updateReplaySetting(long memberId, ReplaySetting setting);

    void updateTitle(@Param("id") long id, @Param("title") String title);

    void updateCategory(@Param("id") long id, @Param("categoryId") Long categoryId);
    long lockForTagUpdate(long id);
    void deleteTags(long channelId);
    void insertTag(@Param("channelId") long channelId, @Param("sortOrder") int sortOrder, @Param("name") String name);
    void deleteLinks(long channelId);
    void insertLink(@Param("channelId") long channelId, @Param("sortOrder") int sortOrder, @Param("url") String url);

    // 올린 이미지의 이름을 바꾼다(#177). name이 null이면 비운다
    void updateProfileImage(@Param("id") long id, @Param("name") String name);

    void updatePreviewImage(@Param("id") long id, @Param("name") String name);

    void updateBannerImage(@Param("id") long id, @Param("name") String name);

    // 채널들이 쓰고 있는 이미지 이름 전부. 정리 작업이 읽는다(ChannelImagePurger)
    List<String> findImageNames();

    // channel.demo = 1. 이미 1이어도 그대로(#14)
    void markDemo(long id);

    // follower_count = follower_count + 1 / - 1. 읽고 더해 쓰지 않는다(#37)
    void increaseFollowerCount(long id);

    void decreaseFollowerCount(long id);

    void updateStreamKey(@Param("id") long id, @Param("hash") String hash, @Param("prefix") String prefix);
}
