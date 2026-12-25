package com.livestream.broadcast;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoMoreInteractions;

import com.livestream.common.error.BusinessException;
import com.livestream.common.error.ErrorCode;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.stream.LongStream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

// 판 고르기·묶음 자르기·끝난 방송 거르기만 본다. 판의 Redis 동작과 SQL은 BroadcastListIntegrationTest가 본다.
// 가짜 DB는 받은 방송 id 중 ended에 없는 것만 돌려준다(순서는 일부러 id 순 — 서비스가 판 순서로 되돌려야 한다)
class BroadcastListServiceTest {

    private static final LocalDateTime BASE = LocalDateTime.of(2026, 11, 29, 9, 0);

    private ViewerSnapshot viewerSnapshot;
    private BroadcastMapper broadcastMapper;
    private BroadcastListService service;
    private final List<Long> ended = new ArrayList<>();

    @BeforeEach
    void setUp() {
        viewerSnapshot = mock(ViewerSnapshot.class);
        broadcastMapper = mock(BroadcastMapper.class);
        service = new BroadcastListService(viewerSnapshot, broadcastMapper);
        given(viewerSnapshot.currentSnapshot()).willReturn(Optional.empty());
        given(broadcastMapper.findLiveRows(anyList())).willAnswer(invocation -> {
            List<Long> ids = invocation.getArgument(0);
            return ids.stream().filter(id -> !ended.contains(id)).sorted().map(BroadcastListServiceTest::row).toList();
        });
    }

    private static BroadcastListRow row(long broadcastId) {
        return new BroadcastListRow(broadcastId, 100 + broadcastId, "채널" + broadcastId, "제목" + broadcastId,
                BASE.plusMinutes(broadcastId), null, null, null, null, null);
    }

    // 방송 from..to를 시청자 수 많은 순으로(앞일수록 많다)
    private static List<RankedBroadcast> ranked(long from, long to) {
        return LongStream.rangeClosed(from, to).mapToObj(id -> new RankedBroadcast(id, 1000 - id)).toList();
    }

    private void currentSnapshotIs(long snapshot) {
        given(viewerSnapshot.currentSnapshot()).willReturn(Optional.of(snapshot));
        given(viewerSnapshot.isAlive(snapshot)).willReturn(true);
    }

    private static List<Long> idsOf(BroadcastListResponse response) {
        return response.items().stream().map(BroadcastListItem::broadcastId).toList();
    }

    @Nested
    @DisplayName("BroadcastListService.list")
    class ListBroadcasts {

        @Test
        @DisplayName("should return items in rank order with each viewer count when the current snapshot is alive")
        void returnsRankOrder() {
            currentSnapshotIs(7);
            given(viewerSnapshot.rank(7, 0, 21)).willReturn(List.of(
                    new RankedBroadcast(3, 9), new RankedBroadcast(1, 5), new RankedBroadcast(2, 5)));

            BroadcastListResponse response = service.list(null, 0);

            assertThat(response.items()).extracting(BroadcastListItem::broadcastId, BroadcastListItem::viewerCount)
                    .containsExactly(tuple(3L, 9L), tuple(1L, 5L), tuple(2L, 5L));
        }

        @Test
        @DisplayName("should return the first 20 with hasMore true and the snapshot number when the snapshot has 25 broadcasts")
        void returnsFirstTwenty() {
            currentSnapshotIs(7);
            given(viewerSnapshot.rank(7, 0, 21)).willReturn(ranked(1, 21));

            BroadcastListResponse response = service.list(null, 0);

            assertThat(List.of(response.snapshot(), response.items().size(), response.hasMore()))
                    .containsExactly(7L, 20, true);
        }

        @Test
        @DisplayName("should return the remaining 5 with hasMore false when asked with the same snapshot from offset 20")
        void returnsRemainingFive() {
            currentSnapshotIs(7);
            given(viewerSnapshot.rank(7, 20, 21)).willReturn(ranked(21, 25));

            BroadcastListResponse response = service.list(7L, 20);

            assertThat(List.of(idsOf(response), response.hasMore()))
                    .containsExactly(List.of(21L, 22L, 23L, 24L, 25L), false);
        }

        @Test
        @DisplayName("should read the requested snapshot even when a newer snapshot is current")
        void readsRequestedSnapshot() {
            currentSnapshotIs(8);
            given(viewerSnapshot.isAlive(7)).willReturn(true);
            given(viewerSnapshot.rank(7, 20, 21)).willReturn(ranked(21, 22));
            given(viewerSnapshot.rank(8, 20, 21)).willReturn(ranked(31, 32));

            BroadcastListResponse response = service.list(7L, 20);

            assertThat(List.of(response.snapshot(), idsOf(response))).containsExactly(7L, List.of(21L, 22L));
        }

        @Test
        @DisplayName("should leave out a broadcast that ended after the snapshot was made")
        void leavesOutEnded() {
            currentSnapshotIs(7);
            given(viewerSnapshot.rank(7, 0, 21)).willReturn(ranked(1, 3));
            ended.add(2L);

            BroadcastListResponse response = service.list(null, 0);

            assertThat(idsOf(response)).containsExactly(1L, 3L);
        }

        @Test
        @DisplayName("should use the title \"{channel name}의 방송\" when the channel has no title")
        void usesDefaultTitle() {
            currentSnapshotIs(7);
            given(viewerSnapshot.rank(7, 0, 21)).willReturn(List.of(new RankedBroadcast(1, 3)));
            given(broadcastMapper.findLiveRows(List.of(1L)))
                    .willReturn(List.of(new BroadcastListRow(1, 101, "하늘", null, BASE, null, null, null, null, null)));

            BroadcastListResponse response = service.list(null, 0);

            assertThat(response.items().getFirst().title()).isEqualTo("하늘의 방송");
        }

        @Test
        @DisplayName("should return hasMore false when the snapshot has exactly 20 broadcasts")
        void noMoreAtExactlyTwenty() {
            currentSnapshotIs(7);
            given(viewerSnapshot.rank(7, 0, 21)).willReturn(ranked(1, 20));

            BroadcastListResponse response = service.list(null, 0);

            assertThat(response.hasMore()).isFalse();
        }

        @Test
        @DisplayName("should keep hasMore true when an ended broadcast is filtered out of a full batch")
        void keepsHasMoreWhenFiltered() {
            currentSnapshotIs(7);
            given(viewerSnapshot.rank(7, 0, 21)).willReturn(ranked(1, 21));
            ended.add(5L);

            BroadcastListResponse response = service.list(null, 0);

            assertThat(List.of(response.items().size(), response.hasMore())).containsExactly(19, true);
        }

        @Test
        @DisplayName("should return an empty list with hasMore false and snapshot null when nothing is live")
        void emptyWhenNothingLive() {
            // 진행 중 방송이 없으면 판의 rank 키가 생기지 않는다 → 살아 있는 판이 없다
            given(viewerSnapshot.currentSnapshot()).willReturn(Optional.of(7L));
            given(viewerSnapshot.isAlive(7)).willReturn(false);
            given(broadcastMapper.findLiveRowsByStart(0, 21)).willReturn(List.of());

            BroadcastListResponse response = service.list(null, 0);

            assertThat(response).isEqualTo(new BroadcastListResponse(null, List.of(), false));
        }

        @Test
        @DisplayName("should return the current snapshot's first batch and number when the requested snapshot has expired")
        void expiredSnapshotGivesCurrentFirstBatch() {
            currentSnapshotIs(8);
            given(viewerSnapshot.isAlive(5)).willReturn(false);
            given(viewerSnapshot.rank(8, 0, 21)).willReturn(ranked(1, 2));

            BroadcastListResponse response = service.list(5L, 20);

            assertThat(List.of(response.snapshot(), idsOf(response))).containsExactly(8L, List.of(1L, 2L));
        }

        @Test
        @DisplayName("should list live broadcasts by start time without viewer counts and with snapshot null when no current snapshot is alive")
        void fallsBackToStartOrder() {
            given(broadcastMapper.findLiveRowsByStart(0, 21)).willReturn(List.of(row(4), row(2)));

            BroadcastListResponse response = service.list(null, 0);

            assertThat(response).isEqualTo(new BroadcastListResponse(null, List.of(
                    new BroadcastListItem(4, 104, "채널4", "제목4", null, BASE.plusMinutes(4), null, List.of(), null, null),
                    new BroadcastListItem(2, 102, "채널2", "제목2", null, BASE.plusMinutes(2), null, List.of(), null, null)), false));
        }

        @Test
        @DisplayName("should fall back from offset 0 when an expired snapshot is requested and no current snapshot is alive")
        void fallbackFromZeroForExpiredSnapshot() {
            given(viewerSnapshot.isAlive(5)).willReturn(false);
            given(broadcastMapper.findLiveRowsByStart(0, 21)).willReturn(List.of(row(1)));

            service.list(5L, 20);

            verify(broadcastMapper).findLiveRowsByStart(0, 21);
        }

        @Test
        @DisplayName("should read the live rows once when a page of the main list is requested")
        void readsRowsOnce() {
            currentSnapshotIs(7);
            given(viewerSnapshot.rank(7, 0, 21)).willReturn(ranked(1, 5));

            BroadcastListResponse response = service.list(null, 0);

            assertThat(response.items()).hasSize(5);
            verify(broadcastMapper).findLiveRows(anyList());
            verifyNoMoreInteractions(broadcastMapper);
        }

        @Test
        @DisplayName("should reject a negative offset with INVALID_INPUT")
        void rejectsNegativeOffset() {
            assertThatThrownBy(() -> service.list(null, -1))
                    .isInstanceOf(BusinessException.class)
                    .extracting("code")
                    .isEqualTo(ErrorCode.INVALID_INPUT);
        }
    }
}
