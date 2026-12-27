package com.livestream.video;

import java.time.Instant;
import java.util.List;

record VideoItem(long id, VideoChannel channel, String title, VideoKind kind, Integer durationSeconds, long views,
                 Instant publishedAt, List<String> tags, String imageName, boolean partial, Long liveViewers) {
    static VideoItem from(VideoMapper.Row row) {
        return new VideoItem(row.id(), new VideoChannel(row.channelId(), row.channelName(), row.profileImage()),
                row.title(), row.kind(), row.durationSeconds(), row.views(), row.publishedAt(),
                row.tags() == null ? List.of() : List.of(row.tags().split(",")),
                row.imageName(), row.partial(), row.liveViewers());
    }
}
