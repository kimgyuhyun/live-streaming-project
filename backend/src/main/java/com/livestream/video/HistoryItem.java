package com.livestream.video;

import java.time.Instant;

record HistoryItem(VideoItem video, int positionSeconds, Instant watchedAt) {}
