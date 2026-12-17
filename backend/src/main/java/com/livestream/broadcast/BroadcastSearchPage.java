package com.livestream.broadcast;

import java.util.List;

record BroadcastSearchPage(Long snapshot, List<BroadcastListItem> items, boolean hasMore, String nextCursor) {
}
