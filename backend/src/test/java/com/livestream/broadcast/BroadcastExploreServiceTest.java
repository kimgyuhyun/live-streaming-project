package com.livestream.broadcast;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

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
import org.springframework.web.server.ResponseStatusException;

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
                    new BroadcastListRow(id, id, "채널", "제목", start, null, null, "게임")).toList();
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
                assertThatThrownBy(() -> page(null)).isInstanceOfSatisfying(ResponseStatusException.class,
                        error -> assertThat(error.getStatusCode().value()).isEqualTo(503));
            }
        }

    }
}
