package com.livestream.video;

import java.util.List;

record VideoPage(List<VideoItem> items, boolean hasMore) {}
