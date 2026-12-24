package com.livestream.broadcast;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;

import com.livestream.common.error.BusinessException;
import com.livestream.common.error.ErrorCode;
import io.lettuce.core.RedisException;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.LongStream;
import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.dao.QueryTimeoutException;
import org.springframework.data.redis.RedisConnectionFailureException;
import org.springframework.data.redis.RedisSystemException;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

class LiveCategoryServiceTest {

    private static final long SNAPSHOT = 7;

    private final ViewerSnapshot snapshots = mock(ViewerSnapshot.class);
    private final BroadcastMapper mapper = mock(BroadcastMapper.class);
    private final LiveCategoryService service = new LiveCategoryService(snapshots, mapper);

    private static LiveCategoryRow chat(long broadcastId) {
        return new LiveCategoryRow(broadcastId, 43, "저스트 채팅", 43);
    }

    private static LiveCategoryRow music(long broadcastId) {
        return new LiveCategoryRow(broadcastId, 44, "음악", 44);
    }

    private static LiveCategoryRow study(long broadcastId) {
        return new LiveCategoryRow(broadcastId, 50, "공부", 50);
    }

    private void snapshotAlive() {
        given(snapshots.currentSnapshot()).willReturn(Optional.of(SNAPSHOT));
        given(snapshots.isSearchSnapshotAlive(SNAPSHOT)).willReturn(true);
    }

    private static void unavailable(ThrowingCallable call) {
        assertThatExceptionOfType(BusinessException.class).isThrownBy(call)
                .extracting(BusinessException::getCode)
                .returns("VIEWER_COUNT_UNAVAILABLE", ErrorCode::name)
                .returns(HttpStatus.SERVICE_UNAVAILABLE, ErrorCode::getStatus);
    }

    @Nested
    @DisplayName("findLiveCategories")
    class FindLiveCategories {

        @Test
        @DisplayName("should query the database once and read every viewer count in one batch when 30 broadcasts are live")
        void readsOnce() {
            snapshotAlive();
            List<Long> ids = LongStream.rangeClosed(1, 30).boxed().toList();
            given(mapper.findLiveCategoryRows()).willReturn(ids.stream().map(LiveCategoryServiceTest::music).toList());
            given(snapshots.readSearchCounts(SNAPSHOT, ids))
                    .willReturn(ids.stream().collect(Collectors.toMap(Function.identity(), id -> 2L)));

            assertThat(service.findLiveCategories()).containsExactly(new LiveCategory(44, "음악", 60L, 30));

            verify(mapper).findLiveCategoryRows();
            verifyNoMoreInteractions(mapper);
            verify(snapshots).readSearchCounts(anyLong(), anyList());
        }

        @Test
        @DisplayName("should put a category with 6 viewers and 1 broadcast before one with 5 viewers and 2 broadcasts when ordering")
        void ordersByViewersFirst() {
            snapshotAlive();
            given(mapper.findLiveCategoryRows()).willReturn(List.of(music(1), music(2), study(3)));
            given(snapshots.readSearchCounts(eq(SNAPSHOT), anyList())).willReturn(Map.of(1L, 3L, 2L, 2L, 3L, 6L));

            assertThat(service.findLiveCategories())
                    .containsExactly(new LiveCategory(50, "공부", 6L, 1), new LiveCategory(44, "음악", 5L, 2));
        }

        @Test
        @DisplayName("should order 공부, 저스트 채팅, 음악 when all have 5 viewers and 공부 has 2 broadcasts and the others 1")
        void breaksTies() {
            snapshotAlive();
            given(mapper.findLiveCategoryRows()).willReturn(List.of(music(1), chat(2), study(3), study(4)));
            given(snapshots.readSearchCounts(eq(SNAPSHOT), anyList()))
                    .willReturn(Map.of(1L, 5L, 2L, 5L, 3L, 1L, 4L, 4L));

            assertThat(service.findLiveCategories()).containsExactly(
                    new LiveCategory(50, "공부", 5L, 2),
                    new LiveCategory(43, "저스트 채팅", 5L, 1),
                    new LiveCategory(44, "음악", 5L, 1));
        }

        @Test
        @DisplayName("should return an empty list without reading viewer counts when no categorized broadcast is live")
        void returnsEmpty() {
            snapshotAlive();
            given(mapper.findLiveCategoryRows()).willReturn(List.of());

            assertThat(service.findLiveCategories()).isEmpty();

            verify(snapshots, never()).readSearchCounts(anyLong(), anyList());
        }

        @Test
        @DisplayName("should throw VIEWER_COUNT_UNAVAILABLE without a database query when Redis cannot connect")
        void handlesConnectionFailure() {
            given(snapshots.currentSnapshot()).willThrow(new RedisConnectionFailureException("offline"));

            unavailable(service::findLiveCategories);

            verifyNoInteractions(mapper);
        }

        @Test
        @DisplayName("should throw VIEWER_COUNT_UNAVAILABLE when Redis times out while reading viewer counts")
        void handlesTimeout() {
            snapshotAlive();
            given(mapper.findLiveCategoryRows()).willReturn(List.of(music(1)));
            given(snapshots.readSearchCounts(SNAPSHOT, List.of(1L))).willThrow(new QueryTimeoutException("timed out"));

            unavailable(service::findLiveCategories);
        }

        @Test
        @DisplayName("should throw VIEWER_COUNT_UNAVAILABLE when Redis rejects commands while disconnected")
        void handlesRejection() {
            given(snapshots.currentSnapshot()).willThrow(new RedisSystemException("rejected", new RedisException("Currently not connected. Commands are rejected.")));

            unavailable(service::findLiveCategories);
        }

        @Test
        @DisplayName("should throw VIEWER_COUNT_UNAVAILABLE when the snapshot expires while viewer counts are read")
        void handlesExpiry() {
            snapshotAlive();
            given(mapper.findLiveCategoryRows()).willReturn(List.of(music(1)));
            given(snapshots.readSearchCounts(SNAPSHOT, List.of(1L)))
                    .willThrow(new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE));

            unavailable(service::findLiveCategories);
        }
    }
}
