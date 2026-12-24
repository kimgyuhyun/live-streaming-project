package com.livestream.notification;

import java.time.OffsetDateTime;

// 새로 만든 방송 시작 알림. Redis 채널과 화면으로 보내는 SSE 이벤트가 같은 내용을 쓴다(PRD viewer V8)
record NewNotification(long broadcastId, long channelId, String channelName, String title, OffsetDateTime startedAt) {
}
