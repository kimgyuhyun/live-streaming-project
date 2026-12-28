package com.livestream.video;

import java.util.List;

record HistoryPage(List<HistoryItem> items, boolean hasMore) {}
