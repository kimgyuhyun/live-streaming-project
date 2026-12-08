package com.livestream.broadcast;

import java.time.Clock;

class StudioLiveAnalyticsService {

    StudioLiveAnalyticsService(BroadcastMapper mapper, Clock clock) {
    }

    LiveAnalyticsResponse liveAnalytics(long memberId, LiveAnalyticsPeriod period) {
        throw new UnsupportedOperationException("not implemented");
    }
}
