package com.livestream.donation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

import com.livestream.common.error.BusinessException;
import com.livestream.common.error.ErrorCode;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataAccessResourceFailureException;

// 세 클래스의 트랜잭션은 PointRequestIntegrationTest에서 본다. 여기서는 흐름(어느 단계를 부르는가)만 본다
class PointRequestGuardTest {

    private static final long MEMBER_ID = 7L;
    private static final String KEY = "3f2b8c1e-9a4d-4e7b-b6c5-0d1e2f3a4b5c";
    private static final PointRequestCommand COMMAND =
            new PointRequestCommand(MEMBER_ID, KEY, PointRequestKind.CHARGE, "f".repeat(64));

    private final PointRequestClaimer claimer = mock(PointRequestClaimer.class);
    private final PointRequestFailureRecorder failureRecorder = mock(PointRequestFailureRecorder.class);
    private final AtomicInteger workRuns = new AtomicInteger();

    // 진짜 Completer 대신 work를 그대로 부르고 그 결과를 201로 싸는 가짜(트랜잭션 없음)
    private final PointRequestCompleter completer = new PointRequestCompleter(null, null) {
        @Override
        StoredResponse complete(long memberId, String requestKey, Supplier<?> work) {
            return new StoredResponse(201, String.valueOf(work.get()));
        }
    };

    private final PointRequestGuard guard =
            new PointRequestGuard(claimer, completer, failureRecorder, mock(PointRateLimiter.class));

    private Supplier<Object> countingWork(Object result) {
        return () -> {
            workRuns.incrementAndGet();
            return result;
        };
    }

    @Nested
    @DisplayName("PointRequestGuard.handle")
    class Handle {

        @Test
        @DisplayName("should run the work and return its stored 201 when the claim is acquired")
        void runsWork() {
            given(claimer.claim(COMMAND)).willReturn(Optional.empty());

            StoredResponse response = guard.handle(COMMAND, countingWork("{\"amount\":1000}"));

            assertThat(response).isEqualTo(new StoredResponse(201, "{\"amount\":1000}"));
        }

        @Test
        @DisplayName("should return the stored response without running the work when the claim returns a replay")
        void replays() {
            StoredResponse stored = new StoredResponse(201, "{\"amount\":1000,\"balance\":1000}");
            given(claimer.claim(COMMAND)).willReturn(Optional.of(stored));

            StoredResponse response = guard.handle(COMMAND, countingWork("{}"));

            assertThat(workRuns.get()).isZero();
            assertThat(response).isSameAs(stored);
        }

        @Test
        @DisplayName("should record the business failure and return it when the work throws a BusinessException")
        void recordsFailure() {
            given(claimer.claim(COMMAND)).willReturn(Optional.empty());
            BusinessException failure = new BusinessException(ErrorCode.POINT_BALANCE_LIMIT);
            StoredResponse recorded = new StoredResponse(409, "{\"code\":\"POINT_BALANCE_LIMIT\"}");
            given(failureRecorder.record(MEMBER_ID, KEY, failure)).willReturn(recorded);

            StoredResponse response = guard.handle(COMMAND, () -> {
                throw failure;
            });

            assertThat(response).isSameAs(recorded);
        }

        @Test
        @DisplayName("should rethrow without recording when the work throws a non-business exception")
        void rethrowsOtherFailure() {
            given(claimer.claim(COMMAND)).willReturn(Optional.empty());
            DataAccessResourceFailureException dbDown = new DataAccessResourceFailureException("connection lost");

            assertThatThrownBy(() -> guard.handle(COMMAND, () -> {
                throw dbDown;
            })).isSameAs(dbDown);
            verify(failureRecorder, never()).record(anyLong(), any(), any());
        }

        @Test
        @DisplayName("should return the stored response of the request that finished first when the business failure cannot be recorded because the record is already DONE")
        void replaysWhenFailureLost() {
            StoredResponse stored = new StoredResponse(201, "{\"amount\":300}");
            given(claimer.claim(COMMAND)).willReturn(Optional.empty(), Optional.of(stored));
            BusinessException failure = new BusinessException(ErrorCode.POINT_INSUFFICIENT);
            given(failureRecorder.record(MEMBER_ID, KEY, failure)).willThrow(new PointRequestAlreadyDoneException());

            StoredResponse response = guard.handle(COMMAND, () -> {
                throw failure;
            });

            assertThat(response).isSameAs(stored);
        }
    }
}
