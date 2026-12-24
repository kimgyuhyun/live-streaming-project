package com.livestream.broadcast;

import com.livestream.common.error.BusinessException;
import com.livestream.common.error.ErrorCode;
import com.livestream.common.redis.RedisUnavailable;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

// 카테고리별 시청자 수·방송 수(#165, PRD viewer V6). 요청마다 합치고 nginx가 1초 담는다.
// 살아 있는 판이 있으면 그 판에 있는 방송만 센다(막 시작한 방송은 다음 판부터). 없으면 진행 중 방송을 모두 세고 시청자 수를 뺀다
@Service
class LiveCategoryService {

    private static final Logger log = LoggerFactory.getLogger(LiveCategoryService.class);

    // 인기순. 동점은 정렬 전의 순서(카테고리의 정해진 순서)를 지킨다
    private static final Comparator<LiveCategory> POPULARITY =
            Comparator.comparing(LiveCategory::viewerCount, Comparator.nullsLast(Comparator.reverseOrder()))
                    .thenComparing(LiveCategory::liveCount, Comparator.reverseOrder());

    private final ViewerSnapshot viewerSnapshot;
    private final BroadcastMapper broadcastMapper;

    LiveCategoryService(ViewerSnapshot viewerSnapshot, BroadcastMapper broadcastMapper) {
        this.viewerSnapshot = viewerSnapshot;
        this.broadcastMapper = broadcastMapper;
    }

    List<LiveCategory> findLiveCategories() {
        try {
            Long snapshot = viewerSnapshot.currentSnapshot().filter(viewerSnapshot::isSearchSnapshotAlive).orElse(null);
            List<LiveCategoryRow> rows = broadcastMapper.findLiveCategoryRows();
            if (rows.isEmpty()) {
                return List.of();
            }
            if (snapshot == null) {
                return byCategory(rows).stream()
                        .map(broadcasts -> summary(broadcasts, null))
                        .sorted(POPULARITY)
                        .toList();
            }
            Map<Long, Long> counts = viewerSnapshot.readSearchCounts(snapshot,
                    rows.stream().map(LiveCategoryRow::broadcastId).toList());
            return byCategory(rows.stream().filter(row -> counts.containsKey(row.broadcastId())).toList()).stream()
                    .map(broadcasts -> summary(broadcasts,
                            broadcasts.stream().mapToLong(row -> counts.get(row.broadcastId())).sum()))
                    .sorted(POPULARITY)
                    .toList();
        } catch (DataAccessException | ResponseStatusException e) {
            if (e instanceof DataAccessException failure && !RedisUnavailable.matches(failure)) {
                throw e;
            }
            // ResponseStatusException은 읽는 도중 판이 만료됐을 때 ViewerSnapshot이 던진다. 그대로 내보내면 오류 코드와 안내 문구가 없는 응답이 나간다
            log.error("Live category counts unavailable", e);
            throw new BusinessException(ErrorCode.VIEWER_COUNT_UNAVAILABLE);
        }
    }

    // 카테고리마다 방송을 묶는다. 묶음은 카테고리의 정해진 순서다
    private static List<List<LiveCategoryRow>> byCategory(List<LiveCategoryRow> rows) {
        return List.copyOf(rows.stream()
                .sorted(Comparator.comparingInt(LiveCategoryRow::sortOrder))
                .collect(Collectors.groupingBy(LiveCategoryRow::categoryId, LinkedHashMap::new, Collectors.toList()))
                .values());
    }

    private static LiveCategory summary(List<LiveCategoryRow> broadcasts, Long viewerCount) {
        LiveCategoryRow first = broadcasts.getFirst();
        return new LiveCategory(first.categoryId(), first.categoryName(), viewerCount, broadcasts.size());
    }
}
