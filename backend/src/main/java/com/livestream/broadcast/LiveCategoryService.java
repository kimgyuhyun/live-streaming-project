package com.livestream.broadcast;

import java.util.List;
import org.springframework.stereotype.Service;

@Service
class LiveCategoryService {

    private final ViewerSnapshot viewerSnapshot;
    private final BroadcastMapper broadcastMapper;

    LiveCategoryService(ViewerSnapshot viewerSnapshot, BroadcastMapper broadcastMapper) {
        this.viewerSnapshot = viewerSnapshot;
        this.broadcastMapper = broadcastMapper;
    }

    List<LiveCategory> findLiveCategories() {
        throw new UnsupportedOperationException("not implemented");
    }
}
