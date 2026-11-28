package com.livestream.broadcast;

import java.util.List;

// 방송 목록 한 묶음(#41). snapshot은 이 묶음을 꺼낸 판 번호 — "더 보기"는 같은 번호로 묻는다. 폴백이면 null
public record BroadcastListResponse(Long snapshot, List<BroadcastListItem> items, boolean hasMore) {
}
