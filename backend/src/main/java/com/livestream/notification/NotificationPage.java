package com.livestream.notification;

import java.util.List;

record NotificationPage(List<NotificationItem> items, boolean hasMore, List<Long> unreadBroadcastIds) {
}
