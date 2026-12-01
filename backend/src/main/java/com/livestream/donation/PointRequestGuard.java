package com.livestream.donation;

import java.util.function.Supplier;
import org.springframework.stereotype.Service;

// 같은 요청 판별 흐름(#74, PRD D2). 트랜잭션 없음: claim → (처리권이면) complete → BusinessException이면 record
@Service
public class PointRequestGuard {

    private final PointRequestClaimer claimer;
    private final PointRequestCompleter completer;
    private final PointRequestFailureRecorder failureRecorder;

    PointRequestGuard(PointRequestClaimer claimer, PointRequestCompleter completer,
                      PointRequestFailureRecorder failureRecorder) {
        this.claimer = claimer;
        this.completer = completer;
        this.failureRecorder = failureRecorder;
    }

    public StoredResponse handle(PointRequestCommand command, Supplier<?> work) {
        throw new UnsupportedOperationException("not implemented");
    }
}
