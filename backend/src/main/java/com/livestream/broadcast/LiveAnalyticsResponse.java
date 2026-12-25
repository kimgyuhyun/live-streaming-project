package com.livestream.broadcast;

import java.util.List;

record LiveAnalyticsResponse(int broadcastCount, long totalSeconds, long donationCount, long donationPoints,
                             List<LiveAnalyticsBroadcast> broadcasts, Long peakViewers, Long averageViewers,
                             Long watchSeconds, Long chatParticipants, Long viewers, Long plays,
                             Double retentionPercent, Double chatPercent) {
}
