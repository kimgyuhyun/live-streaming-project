package com.livestream.video;

import java.util.List;

record StudioVideoPage(List<StudioVideo> items, boolean hasMore) {}
