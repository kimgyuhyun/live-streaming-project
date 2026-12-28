package com.livestream.video;

import com.livestream.category.Category;
import com.livestream.common.error.BusinessException;
import com.livestream.common.error.ErrorCode;
import java.util.List;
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

    VideoPage all(VideoFilter filter) {
        validateOffset(filter.offset());
        if (filter.categoryId() != null && filter.categoryId() < 1) throw new BusinessException(ErrorCode.INVALID_INPUT);
        return page(mapper.all(filter));
    }

    VideoPage channel(long channelId, VideoSort sort, int offset) {
        validateOffset(offset);
        return page(mapper.channel(channelId, sort, offset));
    }

    VideoPage following(long memberId, int offset) {
        validateOffset(offset);
        return page(mapper.following(memberId, offset));
    }

    private void validateOffset(int offset) {
        if (offset < 0) throw new BusinessException(ErrorCode.INVALID_INPUT);
    }

    private VideoPage page(List<VideoMapper.Row> rows) {
        return new VideoPage(rows.stream().limit(PAGE_SIZE).map(VideoItem::from).toList(), rows.size() > PAGE_SIZE);
    }

    VideoDetail detail(long videoId, Long memberId) {
        var row = mapper.detail(videoId, memberId)
                .orElseThrow(() -> new BusinessException(ErrorCode.VIDEO_NOT_FOUND));
        var link = store.signGet(row.objectName());
        Category category = row.categoryId() == null ? null : new Category(row.categoryId(), row.categoryName());
        int resume = row.positionSeconds() != null && row.durationSeconds() - row.positionSeconds() > 10
                ? row.positionSeconds() : 0;
        return new VideoDetail(VideoItem.from(row), category, link.url(), link.expiresAt(), resume);
    }
}
