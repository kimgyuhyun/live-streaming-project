package com.livestream.broadcast;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

import com.livestream.common.error.BusinessException;
import com.livestream.common.error.ErrorCode;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Collectors;
import java.util.stream.LongStream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.dao.QueryTimeoutException;
import org.springframework.data.redis.RedisConnectionFailureException;

class BroadcastExploreServiceTest {
    private final ViewerSnapshot snapshots = mock(ViewerSnapshot.class);
    private final BroadcastMapper mapper = mock(BroadcastMapper.class);
    private final BroadcastSearchService service = new BroadcastSearchService(snapshots, mapper);
    private final BroadcastExploreFilter filter = new BroadcastExploreFilter(null, List.of("게임"), "VIEWERS_DESC");
    private final LocalDateTime start = LocalDateTime.of(2026, 1, 1, 12, 0);

    private BroadcastSearchPage page(String cursor) {
        return service.exploreBroadcasts(new BroadcastExploreRequest(null, filter.tags(), null, cursor));
    }

    private void candidates(List<Long> ids) {
        when(mapper.findLiveExploreCandidates(filter)).thenReturn(ids.stream()
                .map(id -> new BroadcastSearchCandidate(id, start)).toList());
        when(mapper.findLiveExploreRows(anyList(), eq(filter))).thenAnswer(call -> {
            List<Long> selected = call.getArgument(0);
            return selected.reversed().stream().map(id ->
                    new BroadcastListRow(id, id, "채널", "제목", start, null, null, "게임", null, null)).toList();
        });
    }

    private void ranked(List<Long> ids) {
        candidates(ids);
        when(snapshots.currentSnapshot()).thenReturn(Optional.of(7L));
        when(snapshots.isSearchSnapshotAlive(7L)).thenReturn(true);
        when(snapshots.readSearchCounts(7L, ids)).thenReturn(ids.stream()
                .collect(Collectors.toMap(id -> id, id -> 100 - id)));
    }

    private static List<Long> ids(int n) {
        return LongStream.rangeClosed(1, n).boxed().toList();
    }

    @Nested
    class ExploreBroadcasts {
        @Test
        @DisplayName("should return only global rank twenty one with two database reads and one count batch when it alone matches")
        void sparse() throws Exception {
            ranked(ids(21));
            when(mapper.findLiveExploreCandidates(filter)).thenReturn(List.of(new BroadcastSearchCandidate(21, start)));
            when(snapshots.readSearchCounts(7L, List.of(21L))).thenReturn(Map.of(21L, 79L));
            var first = page(null);
            assertThat(first.items()).extracting(BroadcastListItem::broadcastId).containsExactly(21L);
            assertThat(first.items().getFirst().viewerCount()).isEqualTo(79L);
            verify(mapper).findLiveExploreCandidates(filter);
            verify(mapper).findLiveExploreRows(List.of(21L), filter);
            verifyNoMoreInteractions(mapper);
            verify(snapshots).readSearchCounts(7L, List.of(21L));
        }

        @Test
        @DisplayName("should return no items after one database read without count lookup when nothing matches")
        void none() throws Exception {
            ranked(List.of());
            var first = page(null);
            assertThat(first.items()).isEmpty();
            assertThat(first.hasMore()).isFalse();
            verify(mapper).findLiveExploreCandidates(filter);
            verifyNoMoreInteractions(mapper);
            verify(snapshots, never()).readSearchCounts(anyLong(), anyList());
        }

        @Test
        @DisplayName("should return nineteen cards without continuation when nineteen candidates match")
        void page19() throws Exception {
            ranked(ids(19));
            var first = page(null);
            assertThat(first.items()).extracting(BroadcastListItem::broadcastId).containsExactlyElementsOf(ids(19));
            assertThat(first.hasMore()).isFalse();
            assertThat(first.nextCursor()).isNull();
        }

        @Test
        @DisplayName("should return twenty cards without continuation when twenty candidates match")
        void page20() throws Exception {
            ranked(ids(20));
            var first = page(null);
            assertThat(first.items()).extracting(BroadcastListItem::broadcastId).containsExactlyElementsOf(ids(20));
            assertThat(first.hasMore()).isFalse();
            assertThat(first.nextCursor()).isNull();
        }

        @Test
        @DisplayName("should keep zero counts and rank ties in snapshot order when a new broadcast is absent from the snapshot")
        void zeroAndAbsent() throws Exception {
            ranked(ids(10));
            when(snapshots.readSearchCounts(7L, ids(10))).thenReturn(Map.of(9L, 0L, 10L, 0L, 1L, 5L));
            var first = page(null);
            assertThat(first.items()).extracting(BroadcastListItem::broadcastId).containsExactly(1L, 9L, 10L);
            assertThat(first.items()).extracting(BroadcastListItem::viewerCount).containsExactly(5L, 0L, 0L);
            verify(snapshots).readSearchCounts(7L, ids(10));
        }

        @Test
        @DisplayName("should hide counts and continue by start time and numeric ID when no snapshot exists")
        void fallback() throws Exception {
            candidates(ids(21).reversed());
            var rows = ids(21).reversed().stream().map(id -> new BroadcastSearchCandidate(id,
                    id == 21 ? start.minusMinutes(1) : start)).toList();
            when(mapper.findLiveExploreCandidates(filter)).thenReturn(rows);
            var first = page(null);
            assertThat(first.snapshot()).isNull();
            assertThat(first.items()).extracting(BroadcastListItem::broadcastId)
                    .containsExactly(21L, 1L, 2L, 3L, 4L, 5L, 6L, 7L, 8L, 9L, 10L, 11L, 12L, 13L, 14L, 15L, 16L, 17L, 18L, 19L);
            assertThat(first.items()).allMatch(item -> item.viewerCount() == null);
            assertThat(page(first.nextCursor()).items()).extracting(BroadcastListItem::broadcastId).containsExactly(20L);
        }

        @Test
        @DisplayName("should restart from the first page when a snapshot expires or recovers")
        void restart() throws Exception {
            ranked(ids(21));
            var first = page(null);
            assertThat(first.snapshot()).isEqualTo(7L);
            assertThat(first.nextCursor()).isNotNull();
            when(snapshots.isSearchSnapshotAlive(7L)).thenReturn(false);
            var fallback = page(first.nextCursor());
            assertThat(fallback.snapshot()).isNull();
            assertThat(fallback.items()).extracting(BroadcastListItem::broadcastId).containsExactlyElementsOf(ids(20));
            assertThat(fallback.nextCursor()).isNotNull();
            when(snapshots.isSearchSnapshotAlive(7L)).thenReturn(true);
            var recovered = page(fallback.nextCursor());
            assertThat(recovered.snapshot()).isEqualTo(7L);
            assertThat(recovered.items()).extracting(BroadcastListItem::broadcastId).containsExactlyElementsOf(ids(20));
        }

        @Test
        @DisplayName("should return 503 when Redis disconnects or times out")
        void unavailable() throws Exception {
            when(snapshots.currentSnapshot()).thenThrow(new RedisConnectionFailureException("down"))
                    .thenThrow(new QueryTimeoutException("slow"));
            for (int i = 0; i < 2; i++) {
                assertThatThrownBy(() -> page(null)).isInstanceOfSatisfying(BusinessException.class,
                        error -> assertThat(error.getCode()).isEqualTo(ErrorCode.VIEWER_COUNT_UNAVAILABLE));
            }
        }

    }

    private static final List<String> SORTS = List.of("VIEWERS_DESC", "VIEWERS_ASC", "LATEST");

    private BroadcastSearchPage sorted(String sort, String cursor, boolean filtered) {
        return service.exploreBroadcasts(new BroadcastExploreRequest(null,
                filtered ? List.of("게임") : List.of(), sort, cursor));
    }

    private void sortedCandidates(String sort, boolean filtered, List<BroadcastSearchCandidate> candidates) {
        var selected = new BroadcastExploreFilter(null, filtered ? List.of("게임") : List.of(), sort);
        when(mapper.findLiveExploreCandidates(selected)).thenReturn(candidates);
        when(mapper.findLiveExploreRows(anyList(), eq(selected))).thenAnswer(call -> {
            List<Long> ids = call.getArgument(0);
            return ids.reversed().stream().map(id -> new BroadcastListRow(
                    id, id, "채널", "제목", candidates.stream().filter(c -> c.broadcastId() == id)
                    .findFirst().orElseThrow().startedAt(), null, null, "게임", null, null)).toList();
        });
    }

    private List<BroadcastSearchCandidate> starts(int size, boolean equal) {
        return ids(size).reversed().stream().map(id -> new BroadcastSearchCandidate(id,
                equal ? start : start.plusSeconds(id))).toList();
    }

    private void snapshot(long number, List<BroadcastSearchCandidate> candidates, boolean equal) {
        when(snapshots.currentSnapshot()).thenReturn(Optional.of(number));
        when(snapshots.isSearchSnapshotAlive(number)).thenReturn(true);
        when(snapshots.readSearchCounts(eq(number), anyList())).thenReturn(candidates.stream()
                .collect(Collectors.toMap(BroadcastSearchCandidate::broadcastId,
                        c -> equal ? 3L : c.broadcastId())));
    }

    private static List<Long> returned(BroadcastSearchPage page) {
        return page.items().stream().map(BroadcastListItem::broadcastId).toList();
    }

    @Nested
    class SortedExploreBroadcasts {
        @Test
        @DisplayName("should use at most two database reads per page when ascending or latest order has no filters")
        void unfiltered() {
            var candidates = starts(21, false);
            snapshot(7, candidates, false);
            for (String sort : List.of("VIEWERS_ASC", "LATEST")) {
                clearInvocations(mapper);
                sortedCandidates(sort, false, candidates);
                var selected = new BroadcastExploreFilter(null, List.of(), sort);
                List<Long> expected = sort.equals("LATEST") ? ids(21).reversed() : ids(21);
                var first = sorted(sort, null, false);
                assertThat(returned(first)).containsExactlyElementsOf(expected.subList(0, 20));
                verify(mapper).findLiveExploreCandidates(selected);
                verify(mapper).findLiveExploreRows(expected.subList(0, 20), selected);
                verifyNoMoreInteractions(mapper);
                clearInvocations(mapper);
                var next = sorted(sort, first.nextCursor(), false);
                assertThat(returned(next)).containsExactly(expected.getLast());
                verify(mapper).findLiveExploreCandidates(selected);
                verify(mapper).findLiveExploreRows(List.of(expected.getLast()), selected);
                verifyNoMoreInteractions(mapper);
            }
        }

        @Test
        @DisplayName("should follow V2 tie order without duplicates or omissions when each sort paginates nineteen twenty or twenty one equal candidates")
        void ties() {
            for (int size : List.of(19, 20, 21)) {
                var candidates = starts(size, true);
                snapshot(7, candidates, true);
                List<Long> expected = List.of(9L, 8L, 7L, 6L, 5L, 4L, 3L,
                        21L, 20L, 2L, 19L, 18L, 17L, 16L, 15L, 14L, 13L, 12L, 11L, 10L, 1L)
                        .stream().filter(id -> id <= size).toList();
                for (String sort : SORTS) {
                    sortedCandidates(sort, true, candidates);
                    var first = sorted(sort, null, true);
                    assertThat(returned(first)).containsExactlyElementsOf(expected.subList(0, Math.min(size, 20)));
                    assertThat(first.hasMore()).isEqualTo(size == 21);
                    if (size == 21) {
                        assertThat(first.nextCursor()).isNotBlank();
                        var next = sorted(sort, first.nextCursor(), true);
                        assertThat(returned(next)).containsExactly(1L);
                        assertThat(next.hasMore()).isFalse();
                        assertThat(next.nextCursor()).isNull();
                    } else {
                        assertThat(first.nextCursor()).isNull();
                    }
                }
            }
        }

        @Test
        @DisplayName("should continue the old snapshot order excluding newcomers and restart on the new snapshot when the old snapshot expires for each sort")
        void oldSnapshot() {
            for (String sort : SORTS) {
                var old = starts(21, false);
                snapshot(7, old, false);
                sortedCandidates(sort, true, old);
                var first = sorted(sort, null, true);
                var expected = sort.equals("VIEWERS_ASC") ? ids(21) : ids(21).reversed();
                assertThat(returned(first)).containsExactlyElementsOf(expected.subList(0, 20));
                var fresh = starts(22, false);
                sortedCandidates(sort, true, fresh);
                snapshot(8, fresh, false);
                when(snapshots.readSearchCounts(eq(8L), anyList())).thenReturn(ids(22).stream()
                        .collect(Collectors.toMap(id -> id, id -> 22L - id)));
                var oldNext = sorted(sort, first.nextCursor(), true);
                assertThat(oldNext.snapshot()).isEqualTo(7L);
                assertThat(returned(oldNext)).containsExactly(expected.getLast());
                assertThat(oldNext.hasMore()).isFalse();
                when(snapshots.isSearchSnapshotAlive(7L)).thenReturn(false);
                var restarted = sorted(sort, first.nextCursor(), true);
                assertThat(restarted.snapshot()).isEqualTo(8L);
                var freshOrder = sort.equals("VIEWERS_DESC") ? ids(22) : ids(22).reversed();
                assertThat(returned(restarted)).containsExactlyElementsOf(freshOrder.subList(0, 20));
            }
        }

        @Test
        @DisplayName("should hide counts and paginate twenty plus one in start order for each sort then restart when a snapshot recovers")
        void fallbackSorts() {
            var candidates = starts(21, false);
            for (String sort : SORTS) {
                when(snapshots.currentSnapshot()).thenReturn(Optional.empty());
                sortedCandidates(sort, true, candidates);
                var expected = sort.equals("LATEST") ? ids(21).reversed() : ids(21);
                var first = sorted(sort, null, true);
                assertThat(first.snapshot()).isNull();
                assertThat(returned(first)).containsExactlyElementsOf(expected.subList(0, 20));
                assertThat(first.items()).allMatch(item -> item.viewerCount() == null);
                var next = sorted(sort, first.nextCursor(), true);
                assertThat(returned(next)).containsExactly(expected.getLast());
                assertThat(next.items()).allMatch(item -> item.viewerCount() == null);
                assertThat(next.hasMore()).isFalse();
                snapshot(7, candidates, false);
                var recovered = sorted(sort, first.nextCursor(), true);
                assertThat(recovered.snapshot()).isEqualTo(7L);
                var ranked = sort.equals("VIEWERS_ASC") ? ids(21) : ids(21).reversed();
                assertThat(returned(recovered)).containsExactlyElementsOf(ranked.subList(0, 20));
                assertThat(recovered.items()).allMatch(item -> item.viewerCount() != null);
            }
        }

        @Test
        @DisplayName("should preserve numeric ID tie order without a snapshot when latest pagination crosses equal start times")
        void fallbackLatestTie() {
            sortedCandidates("LATEST", true, starts(21, true));
            var first = sorted("LATEST", null, true);
            assertThat(returned(first)).containsExactlyElementsOf(ids(20));
            assertThat(first.hasMore()).isTrue();
            assertThat(returned(sorted("LATEST", first.nextCursor(), true))).containsExactly(21L);
        }

        @Test
        @DisplayName("should return 503 and allow the same cursor to succeed when Redis fails during ascending or latest continuation")
        void retry() {
            var candidates = starts(21, false);
            for (String sort : List.of("VIEWERS_ASC", "LATEST")) {
                snapshot(7, candidates, false);
                sortedCandidates(sort, true, candidates);
                var first = sorted(sort, null, true);
                assertThat(first.nextCursor()).isNotBlank();
                when(snapshots.readSearchCounts(eq(7L), anyList()))
                        .thenThrow(new RedisConnectionFailureException("down"))
                        .thenReturn(ids(21).stream().collect(Collectors.toMap(id -> id, id -> id)));
                assertThatThrownBy(() -> sorted(sort, first.nextCursor(), true))
                        .isInstanceOfSatisfying(BusinessException.class,
                                error -> assertThat(error.getCode()).isEqualTo(ErrorCode.VIEWER_COUNT_UNAVAILABLE));
                var next = sorted(sort, first.nextCursor(), true);
                assertThat(returned(next)).containsExactly(sort.equals("LATEST") ? 1L : 21L);
                assertThat(next.hasMore()).isFalse();
                assertThat(next.snapshot()).isEqualTo(7L);
            }
        }
    }
}
