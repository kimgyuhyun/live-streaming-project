package com.livestream.notification;

import java.time.OffsetDateTime;

record NotificationItem(long broadcastId, long channelId, String channelName, String title,
                        OffsetDateTime startedAt, OffsetDateTime readAt) {
}
