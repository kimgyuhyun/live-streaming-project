package com.livestream.broadcast;

import java.time.LocalDateTime;

// 방송 목록 한 줄의 DB 값(#41). title은 저장값 그대로(NULL 가능)
public record BroadcastListRow(long broadcastId, long channelId, String channelName, String title,
                               LocalDateTime startedAt, Long categoryId, String categoryName, String tagsCsv,
                               String profileImage, String previewImage) {
}
