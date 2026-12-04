package com.livestream.broadcast;

import com.livestream.category.Category;
import com.livestream.common.error.BusinessException;
import com.livestream.common.error.ErrorCode;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.springframework.stereotype.Service;

// 메인 화면 방송 목록(#41, PRD viewer V2). 집계가 만든 판에서 20개씩 꺼내고, 제목·채널 이름은 DB에서 한 번에 읽는다.
// 판 고르기 — 응답 판 번호가 요청과 다르면 언제나 첫 묶음이다(화면은 그때 목록을 새로 그린다):
//   요청한 판이 살아 있으면 그 판에서 offset부터
//   요청한 판이 없거나 만료됐고 지금 판이 살아 있으면 지금 판에서 0부터
//   살아 있는 판이 없으면(집계가 2분 넘게 멈춤) DB의 진행 중 방송을 시작 순으로, 시청자 수 없이(snapshot null).
//   판 번호 없이 왔으면 offset부터, 만료된 판으로 왔으면 0부터
@Service
public class BroadcastListService {

    public static final int PAGE_SIZE = 20;

    private final ViewerSnapshot viewerSnapshot;
    private final BroadcastMapper broadcastMapper;

    BroadcastListService(ViewerSnapshot viewerSnapshot, BroadcastMapper broadcastMapper) {
        this.viewerSnapshot = viewerSnapshot;
        this.broadcastMapper = broadcastMapper;
    }

    public BroadcastListResponse list(Long snapshot, int offset) {
        if (offset < 0) {
            throw new BusinessException(ErrorCode.INVALID_INPUT);
        }
        if (snapshot != null && viewerSnapshot.isAlive(snapshot)) {
            return fromSnapshot(snapshot, offset);
        }
        Long current = viewerSnapshot.currentSnapshot().filter(viewerSnapshot::isAlive).orElse(null);
        if (current != null) {
            return fromSnapshot(current, 0);
        }
        return byStart(snapshot == null ? offset : 0);
    }

    // 21개를 꺼내 21번째가 있으면 hasMore. 앞 20개 중 끝난 방송은 DB가 거른다(그래서 20개보다 적을 수 있다)
    private BroadcastListResponse fromSnapshot(long snapshot, int offset) {
        List<RankedBroadcast> ranked = viewerSnapshot.rank(snapshot, offset, PAGE_SIZE + 1);
        List<RankedBroadcast> page = ranked.stream().limit(PAGE_SIZE).toList();
        if (page.isEmpty()) {
            return new BroadcastListResponse(snapshot, List.of(), false);
        }
        Map<Long, BroadcastListRow> rows = broadcastMapper
                .findLiveRows(page.stream().map(RankedBroadcast::broadcastId).toList()).stream()
                .collect(Collectors.toMap(BroadcastListRow::broadcastId, Function.identity()));
        List<BroadcastListItem> items = page.stream()
                .filter(rankedBroadcast -> rows.containsKey(rankedBroadcast.broadcastId()))
                .map(rankedBroadcast -> item(rows.get(rankedBroadcast.broadcastId()), rankedBroadcast.viewerCount()))
                .toList();
        return new BroadcastListResponse(snapshot, items, ranked.size() > PAGE_SIZE);
    }

    private BroadcastListResponse byStart(int offset) {
        List<BroadcastListRow> rows = broadcastMapper.findLiveRowsByStart(offset, PAGE_SIZE + 1);
        List<BroadcastListItem> items = rows.stream().limit(PAGE_SIZE).map(row -> item(row, null)).toList();
        return new BroadcastListResponse(null, items, rows.size() > PAGE_SIZE);
    }

    // 제목을 정한 적 없으면 "{채널 이름}의 방송"(확정 사양 4절, ChannelService.find와 같은 규칙)
    private static BroadcastListItem item(BroadcastListRow row, Long viewerCount) {
        Category category = row.categoryId() == null ? null : new Category(row.categoryId(), row.categoryName());
        List<String> tags = row.tagsCsv() == null ? List.of() : List.of(row.tagsCsv().split(","));
        return new BroadcastListItem(row.broadcastId(), row.channelId(), row.channelName(),
                Objects.requireNonNullElse(row.title(), row.channelName() + "의 방송"), viewerCount, row.startedAt(),
                category, tags);
    }
}
