package com.livestream.broadcast;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.livestream.category.Category;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Objects;

// 방송 목록 한 줄(#41). 집계가 멈춘 폴백이면 viewerCount가 null이고 JSON에서 빠진다
public record BroadcastListItem(long broadcastId, long channelId, String channelName, String title,
                                @JsonInclude(JsonInclude.Include.NON_NULL) Long viewerCount,
                                LocalDateTime startedAt, Category category, List<String> tags,
                                String profileImage, String previewImage) {

    // 제목을 정한 적 없으면 "{채널 이름}의 방송"(확정 사양 4절, ChannelService.find와 같은 규칙)
    static BroadcastListItem of(BroadcastListRow row, Long viewerCount) {
        Category category = row.categoryId() == null ? null : new Category(row.categoryId(), row.categoryName());
        List<String> tags = row.tagsCsv() == null ? List.of() : List.of(row.tagsCsv().split(","));
        return new BroadcastListItem(row.broadcastId(), row.channelId(), row.channelName(),
                Objects.requireNonNullElse(row.title(), row.channelName() + "의 방송"), viewerCount, row.startedAt(),
                category, tags, row.profileImage(), row.previewImage());
    }
}
