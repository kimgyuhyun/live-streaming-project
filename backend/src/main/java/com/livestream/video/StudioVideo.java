package com.livestream.video;

import com.livestream.category.Category;
import java.time.Instant;
import java.util.List;

record StudioVideo(long id, VideoChannel channel, String title, VideoKind kind, Integer durationSeconds, long views,
                   Instant publishedAt, List<String> tags, String imageName, boolean partial, Long liveViewers,
                   String status, boolean isPublic, String failureReason, boolean retryable, Instant createdAt,
                   Category category) {}
