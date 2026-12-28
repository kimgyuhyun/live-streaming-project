package com.livestream.video;

import org.springframework.stereotype.Service;

@Service
class WatchHistoryService {
    void save(long memberId, long videoId, int positionSeconds) {
        throw new UnsupportedOperationException("not implemented");
    }

    HistoryPage list(long memberId, int offset) {
        throw new UnsupportedOperationException("not implemented");
    }

    void remove(long memberId, long videoId) {
        throw new UnsupportedOperationException("not implemented");
    }

    void clear(long memberId) {
        throw new UnsupportedOperationException("not implemented");
    }
}
