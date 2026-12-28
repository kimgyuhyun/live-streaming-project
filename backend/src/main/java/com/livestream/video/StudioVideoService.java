package com.livestream.video;

import com.livestream.category.CategoryMapper;
import com.livestream.channel.ChannelTagRules;
import com.livestream.common.error.BusinessException;
import com.livestream.common.error.ErrorCode;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.HashSet;
import java.util.Locale;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
class StudioVideoService {
    private static final int PAGE_SIZE = 20;
    static final Duration RETRY_WINDOW = Duration.ofHours(24);
    private final VideoMapper mapper;
    private final CategoryMapper categories;
    private final Clock clock;

    StudioVideoService(VideoMapper mapper, CategoryMapper categories, Clock clock) {
        this.mapper = mapper;
        this.categories = categories;
        this.clock = clock;
    }

    StudioVideoPage list(long memberId, int offset) {
        if (offset < 0) throw new BusinessException(ErrorCode.INVALID_INPUT);
        var rows = mapper.studio(memberId, offset, cutoff(clock.instant()));
        return new StudioVideoPage(rows.stream().limit(PAGE_SIZE).map(StudioVideo::from).toList(),
                rows.size() > PAGE_SIZE);
    }

    static Instant cutoff(Instant now) {
        return now.minus(RETRY_WINDOW);
    }

    @Transactional
    void edit(long memberId, long id, VideoPatch patch) {
        if (!owned(memberId, id).status().equals("READY")) throw new BusinessException(ErrorCode.VIDEO_BUSY);
        validate(patch.title(), patch.categoryId(), patch.tags());
        if (mapper.edit(id, patch, clock.instant()) != 1) throw new BusinessException(ErrorCode.VIDEO_BUSY);
        if (patch.tags() != null) {
            mapper.clearVideoTags(id);
            insertTags(id, patch.tags());
        }
    }

    void insertTags(long id, java.util.List<String> tags) {
        if (tags == null) return;
        for (int i = 0; i < tags.size(); i++) {
            mapper.insertVideoTag(id, i + 1, tags.get(i));
        }
    }

    void validate(String title, Long categoryId, java.util.List<String> tags) {
        if (title != null && (title.isBlank() || title.codePointCount(0, title.length()) > 50)) {
            throw new BusinessException(ErrorCode.INVALID_INPUT);
        }
        if (categoryId != null && categories.findById(categoryId).isEmpty()) {
            throw new BusinessException(ErrorCode.CATEGORY_NOT_FOUND);
        }
        if (tags == null) return;
        if (tags.size() > 5) throw new BusinessException(ErrorCode.INVALID_INPUT);
        var names = new HashSet<String>();
        for (String tag : tags) {
            if (tag == null || !tag.matches(ChannelTagRules.NAME_PATTERN)) throw new BusinessException(ErrorCode.INVALID_INPUT);
            if (!names.add(tag.toLowerCase(Locale.ROOT))) throw new BusinessException(ErrorCode.TAG_DUPLICATED);
        }
    }

    @Transactional
    void delete(long memberId, long id) {
        // 자동 정리가 합계를 읽고 삭제 대상을 고르는 동안 수동 삭제가 끼어들면 한 건 더 지울 수 있다.
        if (mapper.lockQuota("REPLAY") == null) throw new IllegalStateException("저장 한도 기준 행 누락");
        var row = mapper.lockVideo(memberId, id).orElse(null);
        if (row == null || row.status().equals("DELETING")) return;
        if (row.live() || mapper.deleteVideo(id, clock.instant()) != 1) {
            throw new BusinessException(ErrorCode.VIDEO_BUSY);
        }
    }

    @Transactional
    void retry(long memberId, long id) {
        owned(memberId, id);
        Instant now = clock.instant();
        if (mapper.retry(id, cutoff(now), now) != 1) throw new BusinessException(ErrorCode.VIDEO_NOT_RETRYABLE);
    }

    private VideoMapper.OwnedVideo owned(long memberId, long id) {
        return mapper.lockVideo(memberId, id).orElseThrow(() -> new BusinessException(ErrorCode.VIDEO_NOT_FOUND));
    }
}
