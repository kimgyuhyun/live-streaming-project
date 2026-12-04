package com.livestream.broadcast;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.livestream.category.Category;
import java.time.LocalDateTime;
import java.util.List;

// 방송 목록 한 줄(#41). 집계가 멈춘 폴백이면 viewerCount가 null이고 JSON에서 빠진다
public record BroadcastListItem(long broadcastId, long channelId, String channelName, String title,
                                @JsonInclude(JsonInclude.Include.NON_NULL) Long viewerCount,
                                LocalDateTime startedAt, Category category, List<String> tags) {
}
