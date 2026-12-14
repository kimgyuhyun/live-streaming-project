package com.livestream.donation;

import com.livestream.common.error.BusinessException;
import java.util.Optional;
import java.util.function.Supplier;
import org.springframework.stereotype.Service;

// 같은 요청 판별 흐름(#74, PRD D2). 이 클래스에는 트랜잭션이 없다 — 세 단계가 서로 다른 클래스의 서로 다른 트랜잭션이다
// (같은 클래스 안 호출은 트랜잭션 경계가 생기지 않는다, 표준 4절)
@Service
public class PointRequestGuard {

    private final PointRequestClaimer claimer;
    private final PointRequestCompleter completer;
    private final PointRequestFailureRecorder failureRecorder;
    private final PointRateLimiter rateLimiter;

    PointRequestGuard(PointRequestClaimer claimer, PointRequestCompleter completer,
                      PointRequestFailureRecorder failureRecorder, PointRateLimiter rateLimiter) {
        this.claimer = claimer;
        this.completer = completer;
        this.failureRecorder = failureRecorder;
        this.rateLimiter = rateLimiter;
    }

    // 선점 → (처리권이면) 횟수 제한 → 본 처리. 업무 오류면 그 실패를 저장해 돌려준다.
    // 그 밖의 예외(DB 끊김 등)는 저장하지 않고 던진다 — 기록이 PROCESSING으로 남아 만료 뒤 같은 키로 다시 처리된다
    public StoredResponse handle(PointRequestCommand command, Supplier<?> work) {
        Optional<StoredResponse> replay = claimer.claim(command);
        if (replay.isPresent()) {
            return replay.get();
        }
        try {
            return completeOrRecordFailure(command, work);
        } catch (PointRequestAlreadyDoneException lost) {
            // 만료를 넘겨받은 다른 요청이 먼저 끝냈다. 기록이 DONE이라 다시 선점하면 그 결과가 재생된다
            return claimer.claim(command).orElseThrow();
        }
    }

    private StoredResponse completeOrRecordFailure(PointRequestCommand command, Supplier<?> work) {
        try {
            if (command.kind() == PointRequestKind.CANCEL) {
                return completer.completeCancellation(command.memberId(), command.requestKey(), work);
            }
            rateLimiter.check(command.memberId(), command.requestKey());
            return completer.complete(command.memberId(), command.requestKey(), work);
        } catch (BusinessException failure) {
            return failureRecorder.record(command.memberId(), command.requestKey(), failure);
        }
    }
}
