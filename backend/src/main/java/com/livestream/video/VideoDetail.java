package com.livestream.video;

import com.livestream.category.Category;
import java.time.Instant;

record VideoDetail(VideoItem video, Category category, String playbackUrl, Instant expiresAt, int resumeSeconds) {}
