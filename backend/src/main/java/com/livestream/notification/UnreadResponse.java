package com.livestream.notification;

import java.util.List;

record UnreadResponse(List<Long> broadcastIds) {
}
