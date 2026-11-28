package com.livestream.broadcast;

// 순위 판에서 꺼낸 한 줄(#41). 판의 순서(시청자 수 많은 순, 같으면 먼저 시작한 순)대로 온다
record RankedBroadcast(long broadcastId, long viewerCount) {
}
