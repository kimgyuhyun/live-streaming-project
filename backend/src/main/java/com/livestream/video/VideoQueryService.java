package com.livestream.video;

import com.livestream.category.Category;
import com.livestream.common.error.BusinessException;
import com.livestream.common.error.ErrorCode;
import org.springframework.stereotype.Service;

@Service
class VideoQueryService {
    private static final int PAGE_SIZE = 20;
    private final VideoMapper mapper;
    private final VideoStore store;

    VideoQueryService(VideoMapper mapper, VideoStore store) {
        this.mapper = mapper;
        this.store = store;
    }

    VideoPage channel(long channelId, int offset) {
        if (offset < 0) throw new BusinessException(ErrorCode.INVALID_INPUT);
        var rows = mapper.channel(channelId, offset);
        return new VideoPage(rows.stream().limit(PAGE_SIZE).map(VideoItem::from).toList(), rows.size() > PAGE_SIZE);
    }

    VideoDetail detail(long videoId, Long memberId) {
        var row = mapper.detail(videoId, memberId)
                .orElseThrow(() -> new BusinessException(ErrorCode.VIDEO_NOT_FOUND));
        var link = store.signGet(row.objectName());
        Category category = row.categoryId() == null ? null : new Category(row.categoryId(), row.categoryName());
        return new VideoDetail(VideoItem.from(row), category, link.url(), link.expiresAt());
    }
}
