package com.livestream.video;

import com.fasterxml.jackson.annotation.JsonUnwrapped;
import java.time.Instant;

record HistoryItem(@JsonUnwrapped VideoItem video, int positionSeconds, Instant watchedAt) {}
