package com.livestream.broadcast;

import java.time.LocalDateTime;

// 진행 중 방송 한 줄(#39). 시청자 수 판은 방송 id로 센다. 시작 시각은 순위에서 같은 수일 때 먼저 시작한 순(#41)
public record LiveBroadcast(long id, long channelId, LocalDateTime startedAt) {
}
