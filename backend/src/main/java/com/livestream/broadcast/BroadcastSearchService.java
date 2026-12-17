package com.livestream.broadcast;

import org.springframework.stereotype.Service;

@Service
class BroadcastSearchService {
    BroadcastSearchService(ViewerSnapshot viewerSnapshot, BroadcastMapper broadcastMapper) {
    }

    BroadcastSearchPage searchBroadcasts(String q, String cursor) {
        throw new UnsupportedOperationException("not implemented");
    }
}
