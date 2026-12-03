package com.livestream.broadcast;

import com.livestream.chat.ChatService;
import java.time.ZoneOffset;
import org.springframework.stereotype.Service;

@Service
class StudioBroadcastStatsService {

    private final BroadcastMapper broadcasts;
    private final ViewerSnapshot viewerSnapshot;
    private final ChatService chatService;

    StudioBroadcastStatsService(BroadcastMapper broadcasts, ViewerSnapshot viewerSnapshot, ChatService chatService) {
        this.broadcasts = broadcasts;
        this.viewerSnapshot = viewerSnapshot;
        this.chatService = chatService;
    }

    BroadcastStats stats(long memberId) {
        return broadcasts.findLiveByMemberId(memberId).map(this::readStats).orElse(null);
    }

    private BroadcastStats readStats(LiveBroadcast broadcast) {
        ViewerSnapshot.Stats stats = viewerSnapshot.readStats(broadcast);
        return new BroadcastStats(broadcast.startedAt().toInstant(ZoneOffset.UTC), stats.width(), stats.height(),
                stats.bitrateKbps(), stats.viewers(), stats.peakViewers(), stats.averageViewers(),
                chatService.participantCount(broadcast.channelId()));
    }
}
