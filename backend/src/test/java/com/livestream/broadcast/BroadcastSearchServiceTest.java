package com.livestream.broadcast;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static org.springframework.test.web.servlet.setup.MockMvcBuilders.standaloneSetup;

import com.livestream.common.error.BusinessException;
import com.livestream.common.error.ErrorCode;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Collectors;
import java.util.stream.LongStream;
import java.util.stream.Stream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.dao.DataAccessException;
import org.springframework.dao.QueryTimeoutException;
import org.springframework.data.redis.RedisConnectionFailureException;
import org.springframework.data.redis.core.HashOperations;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

class BroadcastSearchServiceTest {
    private static final LocalDateTime START = LocalDateTime.of(2026, 12, 17, 9, 0, 0, 123_456_000);
    private static final String QUERY = "rank";
    private final ViewerSnapshot snapshots = mock(ViewerSnapshot.class);
    private final BroadcastMapper mapper = mock(BroadcastMapper.class);
    private final BroadcastSearchService service = new BroadcastSearchService(snapshots, mapper);

    @BeforeEach
    void detailsAreReturnedInDatabaseOrder() {
        given(mapper.findLiveSearchRows(anyList(), eq(QUERY))).willAnswer(call -> {
            List<Long> ids = call.getArgument(0);
            return ids.stream().sorted().map(BroadcastSearchServiceTest::row).toList();
        });
    }

    @Nested
    @DisplayName("searchBroadcasts")
    class SearchBroadcasts {
        @Test
        @DisplayName("should return the only match with one candidate and one detail query when that broadcast ranks twenty first globally")
        void findsGlobalTail() {
            current(7);
            given(mapper.findLiveSearchCandidates(QUERY)).willReturn(List.of(candidate(21)));
            given(snapshots.readSearchCounts(7, List.of(21L))).willReturn(Map.of(21L, 1L));

            assertThat(ids(service.searchBroadcasts(QUERY, null))).containsExactly(21L);
            verify(mapper).findLiveSearchCandidates(QUERY);
            verify(mapper).findLiveSearchRows(List.of(21L), QUERY);
        }

        @Test
        @DisplayName("should use one batch of counts and preserve V2 order including zero viewers when ranks tie and a newer broadcast is absent from the snapshot")
        void ranksCandidates() {
            current(7);
            given(mapper.findLiveSearchCandidates(QUERY)).willReturn(List.of(candidate(10), candidate(9),
                    new BroadcastSearchCandidate(8, START.minusSeconds(1)), candidate(4),
                    new BroadcastSearchCandidate(40, START.plusSeconds(1))));
            List<Long> candidates = List.of(10L, 9L, 8L, 4L, 40L);
            given(snapshots.readSearchCounts(7, candidates)).willReturn(Map.of(10L, 5L, 9L, 5L, 8L, 5L, 4L, 0L));

            assertThat(service.searchBroadcasts(QUERY, null).items())
                    .extracting(BroadcastListItem::broadcastId, BroadcastListItem::viewerCount)
                    .containsExactly(tuple(8L, 5L), tuple(9L, 5L), tuple(10L, 5L), tuple(4L, 0L));
            verify(snapshots).readSearchCounts(7, candidates);
        }

        @Test
        @DisplayName("should return just the last match from the original snapshot when the current snapshot changes before load more")
        void continuesOriginalRank() {
            current(7);
            twentyOne();
            ranked(7);
            BroadcastSearchPage first = service.searchBroadcasts(QUERY, null);
            assertThat(first.items()).hasSize(20);
            current(8);

            BroadcastSearchPage next = service.searchBroadcasts(QUERY, first.nextCursor());

            assertThat(next.snapshot()).isEqualTo(7L);
            assertThat(ids(next)).containsExactly(21L);
            assertThat(next.nextCursor()).isNull();
        }

        @Test
        @DisplayName("should restart from the first page of the current snapshot when the requested snapshot has expired")
        void restartsOnCurrentRank() {
            current(7);
            twentyOne();
            ranked(7);
            String cursor = service.searchBroadcasts(QUERY, null).nextCursor();
            assertThat(cursor).isNotBlank();
            given(snapshots.isSearchSnapshotAlive(7)).willReturn(false);
            current(8);
            ranked(8);

            BroadcastSearchPage next = service.searchBroadcasts(QUERY, cursor);

            assertThat(next.snapshot()).isEqualTo(8L);
            assertThat(ids(next)).containsExactlyElementsOf(range(20));
        }

        @Test
        @DisplayName("should continue after the last start time and ID when no live snapshot exists across both requests")
        void continuesFallback() {
            twentyOne();
            BroadcastSearchPage first = service.searchBroadcasts(QUERY, null);
            assertThat(ids(first)).containsExactlyElementsOf(range(20));
            assertThat(first.nextCursor()).isNotBlank();

            BroadcastSearchPage next = service.searchBroadcasts(QUERY, first.nextCursor());

            assertThat(next.snapshot()).isNull();
            assertThat(ids(next)).containsExactly(21L);
            assertThat(next.nextCursor()).isNull();
        }

        @Test
        @DisplayName("should continue fallback with a later broadcast whose ID precedes the last broadcast on the first page")
        void comparesStartTimeBeforeIdOnContinuation() {
            List<BroadcastSearchCandidate> candidates = new ArrayList<>();
            candidates.add(new BroadcastSearchCandidate(1L, START.plusSeconds(1)));
            LongStream.rangeClosed(2, 21).mapToObj(BroadcastSearchServiceTest::candidate).forEach(candidates::add);
            given(mapper.findLiveSearchCandidates(QUERY)).willReturn(candidates);

            BroadcastSearchPage first = service.searchBroadcasts(QUERY, null);
            assertThat(ids(first)).doesNotContain(1L).hasSize(20).last().isEqualTo(21L);
            assertThat(first.nextCursor()).isNotBlank();

            BroadcastSearchPage next = service.searchBroadcasts(QUERY, first.nextCursor());

            assertThat(next.snapshot()).isNull();
            assertThat(ids(next)).containsExactly(1L);
            assertThat(next.nextCursor()).isNull();
        }

        @Test
        @DisplayName("should restart from the first ranked page when a snapshot appears after a fallback page")
        void switchesFromFallbackToRank() {
            twentyOne();
            String cursor = service.searchBroadcasts(QUERY, null).nextCursor();
            assertThat(cursor).isNotBlank();
            current(8);
            ranked(8);

            BroadcastSearchPage next = service.searchBroadcasts(QUERY, cursor);

            assertThat(next.snapshot()).isEqualTo(8L);
            assertThat(ids(next)).containsExactlyElementsOf(range(20));
        }

        @Test
        @DisplayName("should accept a two character query when edge whitespace is removed")
        void acceptsMinimum() {
            accepts("\u00a0AB\ufeff", "AB");
        }

        @Test
        @DisplayName("should accept a three character query when it is just above the minimum")
        void acceptsAboveMinimum() {
            accepts("abc", "abc");
        }

        @Test
        @DisplayName("should accept a twenty nine character query when it is just below the maximum")
        void acceptsBelowMaximum() {
            accepts("x".repeat(29), "x".repeat(29));
        }

        @Test
        @DisplayName("should accept a thirty character query when it reaches the maximum")
        void acceptsMaximum() {
            accepts("x".repeat(30), "x".repeat(30));
        }

        @Test
        @DisplayName("should return an empty page without a detail query when no candidate matches")
        void skipsEmptyDetails() {
            assertThat(service.searchBroadcasts(QUERY, null))
                    .isEqualTo(new BroadcastSearchPage(null, List.of(), false, null));
            verify(mapper).findLiveSearchCandidates(QUERY);
            verify(mapper, never()).findLiveSearchRows(anyList(), any());
        }

        @Test
        @DisplayName("should return all nineteen matches with no next cursor when the candidate count is just below the page size")
        void returnsNineteen() {
            assertCompletePage(19);
        }

        @Test
        @DisplayName("should return all twenty matches with no next cursor when the candidate count equals the page size")
        void returnsTwenty() {
            assertCompletePage(20);
        }

        @Test
        @DisplayName("should keep the cursor of candidate twenty and return candidate twenty one on continuation when the first twenty end before details are read")
        void keepsCursorWhenAllFirstDetailsEnd() {
            twentyOne();
            current(7);
            ranked(7);
            given(mapper.findLiveSearchRows(range(20), QUERY)).willReturn(List.of());

            BroadcastSearchPage first = service.searchBroadcasts(QUERY, null);

            assertThat(first.items()).isEmpty();
            assertThat(first.hasMore()).isTrue();
            assertThat(first.nextCursor()).isNotBlank();
            verify(mapper).findLiveSearchRows(range(20), QUERY);
            verify(mapper, times(1)).findLiveSearchRows(anyList(), any());

            BroadcastSearchPage next = service.searchBroadcasts(QUERY, first.nextCursor());
            assertThat(ids(next)).containsExactly(21L);
            assertThat(next.hasMore()).isFalse();
            verify(mapper, times(2)).findLiveSearchCandidates(QUERY);
            verify(mapper, times(2)).findLiveSearchRows(anyList(), any());
        }

        @Test
        @DisplayName("should restart in start time and ID order without viewer counts when the requested snapshot expires and no live snapshot remains")
        void fallsBackAfterExpiry() {
            current(7);
            twentyOne();
            ranked(7);
            String cursor = service.searchBroadcasts(QUERY, null).nextCursor();
            assertThat(cursor).isNotBlank();
            given(snapshots.isSearchSnapshotAlive(7)).willReturn(false);
            given(mapper.findLiveSearchCandidates(QUERY)).willReturn(List.of(candidate(9), candidate(2),
                    new BroadcastSearchCandidate(11, START.minusNanos(1_000))));

            BroadcastSearchPage next = service.searchBroadcasts(QUERY, cursor);

            assertThat(next.snapshot()).isNull();
            assertThat(ids(next)).containsExactly(11L, 2L, 9L);
            assertThat(next.items()).allSatisfy(item -> assertThat(item.viewerCount()).isNull());
        }

        @Test
        @DisplayName("should include broadcasts started after the current pointer was published when neither key of that snapshot exists")
        void treatsPointerWithoutKeysAsNoSnapshot() {
            StringRedisTemplate redis = redisPointingAtSeven();
            given(redis.hasKey("viewers:7:rank")).willReturn(false);
            given(redis.hasKey("viewers:7:count")).willReturn(false);
            given(mapper.findLiveSearchCandidates(QUERY)).willReturn(List.of(candidate(1)));

            BroadcastSearchPage page = redisSearch(redis).searchBroadcasts(QUERY, null);

            assertThat(page.snapshot()).isNull();
            assertThat(ids(page)).containsExactly(1L);
            assertThat(page.items().getFirst().viewerCount()).isNull();
        }

        @Test
        @DisplayName("should return INVALID_INPUT when the query parameter is missing")
        void rejectsMissingQuery() {
            invalid(null, null);
        }

        @Test
        @DisplayName("should return INVALID_INPUT when the query becomes blank after trimming")
        void rejectsBlankQuery() {
            invalid(" \u00a0\t", null);
        }

        @Test
        @DisplayName("should return INVALID_INPUT when the query has one character after trimming")
        void rejectsTooShort() {
            invalid(" a ", null);
        }

        @Test
        @DisplayName("should return INVALID_INPUT when the query has thirty one characters after trimming")
        void rejectsTooLong() {
            invalid("x".repeat(31), null);
        }

        @Test
        @DisplayName("should return INVALID_INPUT when a supplied cursor is empty")
        void rejectsEmptyCursor() {
            invalid(QUERY, "");
        }

        @Test
        @DisplayName("should return INVALID_INPUT when a cursor uses an unknown format or invalid position fields")
        void rejectsMalformedCursor() {
            for (String token : List.of("unknown:7:0:4", "rank:7:-1:x", "start:bad-date:4")) {
                invalid(QUERY, token);
            }
        }

        @Test
        @DisplayName("should fail without a fallback read when the selected snapshot has a rank key but no count key")
        void rejectsMissingCount() {
            assertPartialSnapshotFails(true, false);
        }

        @Test
        @DisplayName("should fail without a fallback read when the selected snapshot has a count key but no rank key")
        void rejectsMissingRank() {
            assertPartialSnapshotFails(false, true);
        }

        @Test
        @DisplayName("should fail without a fallback read when the selected snapshot is gone during the batch read")
        void rejectsExpiryDuringBatch() {
            StringRedisTemplate redis = redisPointingAtSeven();
            given(redis.hasKey("viewers:7:rank")).willReturn(true, false);
            given(redis.hasKey("viewers:7:count")).willReturn(true, false);
            given(redis.opsForHash()).willReturn(mock(org.springframework.data.redis.core.HashOperations.class));
            given(mapper.findLiveSearchCandidates(QUERY)).willReturn(List.of(candidate(1)));

            unavailable(redisSearch(redis));
            verify(mapper).findLiveSearchCandidates(QUERY);
            verify(mapper, never()).findLiveSearchRows(anyList(), any());
        }

        @Test
        @DisplayName("should return a search failure when Redis cannot connect")
        void handlesConnectionError() {
            given(snapshots.currentSnapshot()).willThrow(new RedisConnectionFailureException("offline"));
            unavailable(service);
            verifyNoInteractions(mapper);
        }

        @Test
        @DisplayName("should return a search failure when Redis times out")
        void handlesTimeout() {
            given(snapshots.currentSnapshot()).willThrow(new QueryTimeoutException("timed out"));
            unavailable(service);
            verifyNoInteractions(mapper);
        }

        @ParameterizedTest
        @MethodSource("com.livestream.broadcast.BroadcastSearchServiceTest#redisReadFailures")
        @DisplayName("should return HTTP 503 without a database fallback when Redis fails during a ranked continuation")
        void handlesRankedContinuationFailure(DataAccessException failure) throws Exception {
            current(7);
            twentyOne();
            ranked(7);
            String cursor = service.searchBroadcasts(QUERY, null).nextCursor();
            assertThat(cursor).isNotBlank();
            clearInvocations(mapper, snapshots);
            given(snapshots.readSearchCounts(7, range(21))).willThrow(failure);

            standaloneSetup(new BroadcastSearchController(service)).build()
                    .perform(get("/api/search/broadcasts").param("q", QUERY).param("cursor", cursor))
                    .andExpect(status().isServiceUnavailable());

            verify(snapshots).readSearchCounts(7, range(21));
            verify(mapper).findLiveSearchCandidates(QUERY);
            verifyNoMoreInteractions(mapper);
        }
    }

    @Nested
    @DisplayName("readSearchCounts")
    class ReadSearchCounts {
        @Test
        @DisplayName("should batch counts by candidate ID and distinguish zero viewers from a missing candidate")
        @SuppressWarnings("unchecked")
        void mapsBatchResultsToCandidates() {
            StringRedisTemplate redis = mock(StringRedisTemplate.class);
            HashOperations<String, String, String> counts = mock(HashOperations.class);
            given(redis.<String, String>opsForHash()).willReturn(counts);
            given(redis.hasKey("viewers:7:rank")).willReturn(true);
            given(redis.hasKey("viewers:7:count")).willReturn(true);
            List<String> fields = List.of("42", "8", "19");
            given(counts.multiGet("viewers:7:count", fields)).willReturn(Arrays.asList("0", null, "23"));

            Map<Long, Long> byId = new ViewerSnapshot(redis).readSearchCounts(7, List.of(42L, 8L, 19L));

            assertThat(byId).containsExactlyInAnyOrderEntriesOf(Map.of(42L, 0L, 19L, 23L));
            verify(counts).multiGet("viewers:7:count", fields);
            verifyNoMoreInteractions(counts);
        }
    }

    private static Stream<DataAccessException> redisReadFailures() {
        return Stream.of(new RedisConnectionFailureException("offline"), new QueryTimeoutException("timed out"));
    }

    private void accepts(String untrimmed, String expected) {
        service.searchBroadcasts(untrimmed, null);
        verify(mapper).findLiveSearchCandidates(expected);
    }

    private void invalid(String q, String cursor) {
        assertThatExceptionOfType(BusinessException.class).isThrownBy(() -> service.searchBroadcasts(q, cursor))
                .extracting(BusinessException::getCode).isEqualTo(ErrorCode.INVALID_INPUT);
        verifyNoInteractions(mapper, snapshots);
    }

    private void assertCompletePage(int count) {
        given(mapper.findLiveSearchCandidates(QUERY)).willReturn(range(count).stream().map(BroadcastSearchServiceTest::candidate).toList());
        BroadcastSearchPage page = service.searchBroadcasts(QUERY, null);
        assertThat(ids(page)).containsExactlyElementsOf(range(count));
        assertThat(page.hasMore()).isFalse();
        assertThat(page.nextCursor()).isNull();
    }

    private void assertPartialSnapshotFails(boolean rank, boolean count) {
        StringRedisTemplate redis = redisPointingAtSeven();
        given(redis.hasKey("viewers:7:rank")).willReturn(rank);
        given(redis.hasKey("viewers:7:count")).willReturn(count);
        unavailable(redisSearch(redis));
        verify(mapper, never()).findLiveSearchRows(anyList(), any());
    }

    private static void unavailable(BroadcastSearchService target) {
        assertThatExceptionOfType(ResponseStatusException.class).isThrownBy(() -> target.searchBroadcasts(QUERY, null))
                .extracting(ResponseStatusException::getStatusCode).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE);
    }

    private BroadcastSearchService redisSearch(StringRedisTemplate redis) {
        return new BroadcastSearchService(new ViewerSnapshot(redis), mapper);
    }

    private static StringRedisTemplate redisPointingAtSeven() {
        StringRedisTemplate redis = mock(StringRedisTemplate.class);
        @SuppressWarnings("unchecked")
        ValueOperations<String, String> values = mock(ValueOperations.class);
        given(redis.opsForValue()).willReturn(values);
        given(values.get("viewers:current")).willReturn("7");
        return redis;
    }

    private void current(long snapshot) {
        given(snapshots.currentSnapshot()).willReturn(Optional.of(snapshot));
        given(snapshots.isSearchSnapshotAlive(snapshot)).willReturn(true);
    }

    private void twentyOne() {
        given(mapper.findLiveSearchCandidates(QUERY)).willReturn(range(21).stream().map(BroadcastSearchServiceTest::candidate).toList());
    }

    private void ranked(long snapshot) {
        given(snapshots.readSearchCounts(snapshot, range(21))).willReturn(range(21).stream()
                .collect(Collectors.toMap(id -> id, id -> 22 - id)));
    }

    private static List<Long> range(int count) {
        return LongStream.rangeClosed(1, count).boxed().toList();
    }

    private static List<Long> ids(BroadcastSearchPage page) {
        return page.items().stream().map(BroadcastListItem::broadcastId).toList();
    }

    private static BroadcastSearchCandidate candidate(long id) {
        return new BroadcastSearchCandidate(id, START);
    }

    private static BroadcastListRow row(long id) {
        return new BroadcastListRow(id, id + 100, "채널 " + id, "제목 " + id, START, null, null, null);
    }
}
