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
        Long peakViewers = null;
        Long watchSeconds = null;
        Long chatParticipants = null;
        long durationWithViewerMetrics = 0;
        Long viewers = null;
        Long plays = null;
        // 기간 비율의 분자와 분모. 방송마다 필요한 값이 모두 있을 때만 더한다
        long watchedSeconds = 0;
        long watchableSeconds = 0;
        long chattingViewers = 0;
        long chattableViewers = 0;
        for (var row : rows) {
            Instant started = row.startedAt().toInstant(ZoneOffset.UTC);
            Instant ended = row.endedAt() == null ? null : row.endedAt().toInstant(ZoneOffset.UTC);
            long duration = Duration.between(started, ended == null ? now : ended).toSeconds();
            Long rowPeak = ended == null ? null : row.peakViewers();
            Long rowAverage = ended == null ? null : row.averageViewers();
            Long rowChatParticipants = ended == null ? null : row.chatParticipants();
            Long rowWatchSeconds = ended == null ? null : watchSeconds(row, duration);
            Long rowViewers = ended == null ? null : row.viewers();
            Long rowPlays = ended == null ? null : row.plays();
            Long rowAverageWatchSeconds = null;
            Double rowRetention = null;
            Double rowChatPercent = null;
            // 탭을 여러 개 열거나 영상을 끄고 채팅만 하면 100%를 넘을 수 있어 방송마다 상한에서 자른다(PRD viewer V9)
            if (rowViewers != null && rowWatchSeconds != null) {
                long watchable = rowViewers * duration;
                long watched = Math.min(rowWatchSeconds, watchable);
                rowAverageWatchSeconds = rowViewers == 0 ? null : Math.round(watched / (double) rowViewers);
                rowRetention = percent(watched, watchable);
                watchedSeconds += watched;
                watchableSeconds += watchable;
            }
            if (rowViewers != null && rowChatParticipants != null) {
                long chatting = Math.min(rowChatParticipants, rowViewers);
                rowChatPercent = percent(chatting, rowViewers);
                chattingViewers += chatting;
                chattableViewers += rowViewers;
            }
            broadcasts.add(new LiveAnalyticsBroadcast(
                    row.broadcastId(), started, ended, duration, row.donationCount(), row.donationPoints(),
                    rowPeak, rowAverage, rowWatchSeconds, rowChatParticipants,
                    rowViewers, rowPlays, rowAverageWatchSeconds, rowRetention, rowChatPercent));
            totalSeconds += duration;
            donationCount += row.donationCount();
            donationPoints += row.donationPoints();
            if (rowPeak != null && (peakViewers == null || rowPeak > peakViewers)) {
                peakViewers = rowPeak;
            }
            if (rowWatchSeconds != null) {
                watchSeconds = (watchSeconds == null ? 0 : watchSeconds) + rowWatchSeconds;
                durationWithViewerMetrics += duration;
            }
            if (rowChatParticipants != null) {
                chatParticipants = (chatParticipants == null ? 0 : chatParticipants) + rowChatParticipants;
            }
            if (rowViewers != null) {
                viewers = (viewers == null ? 0 : viewers) + rowViewers;
            }
            if (rowPlays != null) {
                plays = (plays == null ? 0 : plays) + rowPlays;
            }
        }
        Long averageViewers = durationWithViewerMetrics == 0 ? null
                : Math.round(watchSeconds / (double) durationWithViewerMetrics);
        return new LiveAnalyticsResponse(broadcasts.size(), totalSeconds, donationCount, donationPoints, broadcasts,
                peakViewers, averageViewers, watchSeconds, chatParticipants, viewers, plays,
                percent(watchedSeconds, watchableSeconds), percent(chattingViewers, chattableViewers));
    }

    // 끝날 때 남긴 값을 쓴다. 그 값이 없는 예전 방송은 반올림한 평균으로 구한다
    private static Long watchSeconds(BroadcastMapper.LiveAnalyticsRow row, long duration) {
        if (row.watchSeconds() != null) {
            return row.watchSeconds();
        }
        return row.averageViewers() == null ? null : row.averageViewers() * duration;
    }

    // 소수 첫째 자리까지. 나눌 값이 없으면 null
    private static Double percent(long part, long whole) {
        return whole == 0 ? null : Math.round(part * 1000.0 / whole) / 10.0;
    }
}
