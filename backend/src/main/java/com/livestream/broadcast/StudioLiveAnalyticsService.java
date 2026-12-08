package com.livestream.broadcast;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

@Service
class StudioLiveAnalyticsService {

    private final BroadcastMapper mapper;
    private final Clock clock;

    @Autowired
    StudioLiveAnalyticsService(BroadcastMapper mapper) {
        this(mapper, Clock.systemUTC());
    }

    StudioLiveAnalyticsService(BroadcastMapper mapper, Clock clock) {
        this.mapper = mapper;
        this.clock = clock;
    }

    LiveAnalyticsResponse liveAnalytics(long memberId, LiveAnalyticsPeriod period) {
        var rows = mapper.findLiveAnalytics(memberId, period.startAt(), period.endAt());
        Instant now = clock.instant();
        List<LiveAnalyticsBroadcast> broadcasts = new ArrayList<>(rows.size());
        long totalSeconds = 0;
        long donationCount = 0;
        long donationPoints = 0;
        for (var row : rows) {
            Instant started = row.startedAt().toInstant(ZoneOffset.UTC);
            Instant ended = row.endedAt() == null ? null : row.endedAt().toInstant(ZoneOffset.UTC);
            long duration = Duration.between(started, ended == null ? now : ended).toSeconds();
            broadcasts.add(new LiveAnalyticsBroadcast(
                    row.broadcastId(), started, ended, duration, row.donationCount(), row.donationPoints()));
            totalSeconds += duration;
            donationCount += row.donationCount();
            donationPoints += row.donationPoints();
        }
        return new LiveAnalyticsResponse(broadcasts.size(), totalSeconds, donationCount, donationPoints, broadcasts);
    }
}
