package com.livestream.broadcast;

import java.time.LocalDateTime;

record LiveAnalyticsPeriod(LocalDateTime startAt, LocalDateTime endAt) {

    static LiveAnalyticsPeriod of(String from, String to) {
        throw new UnsupportedOperationException("not implemented");
    }
}
