package com.livestream.video;

import com.livestream.category.Category;
import java.time.Instant;
import java.util.List;

record StudioVideo(long id, VideoChannel channel, String title, VideoKind kind, Integer durationSeconds, long views,
                   Instant publishedAt, List<String> tags, String imageName, boolean partial, Long liveViewers,
                   String status, boolean isPublic, String failureReason, boolean retryable, Instant createdAt,
                   Category category, Instant retryUntil) {
    static StudioVideo from(VideoMapper.StudioRow row) {
        var category = row.categoryId() == null ? null : new Category(row.categoryId(), row.categoryName());
        return new StudioVideo(row.id(), new VideoChannel(row.channelId(), row.channelName(), row.profileImage()),
                row.title(), row.kind(), row.durationSeconds(), row.views(), row.publishedAt(),
                row.tags() == null ? List.of() : List.of(row.tags().split(",")), row.imageName(), row.partial(),
                row.liveViewers(), row.status(), row.isPublic(), row.failureReason(), row.retryable(), row.createdAt(),
                category, row.retryable() ? row.processingBaseAt().plus(StudioVideoService.RETRY_WINDOW) : null);
    }
}
