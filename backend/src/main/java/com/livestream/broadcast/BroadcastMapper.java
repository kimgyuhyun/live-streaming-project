package com.livestream.broadcast;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

// SQL은 resources/mapper/broadcast/BroadcastMapper.xml
@Mapper
public interface BroadcastMapper {

    // 진행 중 방송을 하나 만든다. 이미 진행 중이면 uk_broadcast_live_channel 위반(DuplicateKeyException)
    void insertLive(long channelId);

    record EndMetrics(Long peakViewers, Long averageViewers, Long chatParticipants,
                      Long viewerSum, Long viewerSamples, Long viewers, Long plays) {
    }

    // 같은 방송이 아직 진행 중일 때만 종료 시각과 지표를 함께 기록한다.
    int endLive(@Param("broadcastId") long broadcastId, @Param("metrics") EndMetrics metrics);

    Optional<Long> findLiveIdByChannelId(long channelId);

    Optional<LiveBroadcast> findLiveByMemberId(long memberId);

    List<Long> findLiveChannelIds();

    // 진행 중 방송 전부(#39 시청자 수 집계)
    List<LiveBroadcast> findLiveBroadcasts();

    // 주어진 방송 중 아직 진행 중인 것의 목록 한 줄(#41). 순서는 정하지 않는다. 빈 목록으로 부르지 않는다
    List<BroadcastListRow> findLiveRows(@Param("broadcastIds") List<Long> broadcastIds);

    // 카테고리가 있는 진행 중 방송 전부(#165)
    List<LiveCategoryRow> findLiveCategoryRows();

    List<BroadcastSearchCandidate> findLiveSearchCandidates(@Param("q") String q);

    List<BroadcastListRow> findLiveSearchRows(@Param("broadcastIds") List<Long> broadcastIds, @Param("q") String q);

    // 진행 중 방송을 시작 순(같으면 id 순)으로 offset부터 limit개(#41 집계가 멈춘 폴백)
    List<BroadcastListRow> findLiveRowsByStart(@Param("offset") int offset, @Param("limit") int limit);

    record LiveAnalyticsRow(long broadcastId, LocalDateTime startedAt, LocalDateTime endedAt,
                            long donationCount, long donationPoints, Long peakViewers, Long averageViewers,
                            Long chatParticipants, Long viewers, Long plays, Long watchSeconds) {
    }

    List<LiveAnalyticsRow> findLiveAnalytics(@Param("memberId") long memberId, @Param("startAt") LocalDateTime startAt,
                                              @Param("endAt") LocalDateTime endAt);

    List<BroadcastSearchCandidate> findLiveExploreCandidates(@Param("filter") BroadcastExploreFilter filter);

    List<BroadcastListRow> findLiveExploreRows(@Param("broadcastIds") List<Long> broadcastIds,
                                               @Param("filter") BroadcastExploreFilter filter);
}
