package com.livestream.broadcast;

import org.springframework.stereotype.Service;

// 메인 화면 방송 목록(#41, PRD viewer V2)
@Service
public class BroadcastListService {

    public static final int PAGE_SIZE = 20;

    private final ViewerSnapshot viewerSnapshot;
    private final BroadcastMapper broadcastMapper;

    BroadcastListService(ViewerSnapshot viewerSnapshot, BroadcastMapper broadcastMapper) {
        this.viewerSnapshot = viewerSnapshot;
        this.broadcastMapper = broadcastMapper;
    }

    public BroadcastListResponse list(Long snapshot, int offset) {
        throw new UnsupportedOperationException("not implemented");
    }
}
