package com.livestream.donation;

import java.util.Optional;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

// 1. 선점 — 짧은 트랜잭션(#74, PRD D2)
@Component
class PointRequestClaimer {

    private final PointRequestMapper pointRequestMapper;

    PointRequestClaimer(PointRequestMapper pointRequestMapper) {
        this.pointRequestMapper = pointRequestMapper;
    }

    // 비어 있으면 처리권을 얻었다. 값이 있으면 재생할 응답.
    // 지문이 다르면 BusinessException(POINT_REQUEST_KEY_REUSED),
    // 만료 전 PROCESSING(또는 넘겨받기 0행)이면 RetryLaterException(POINT_REQUEST_IN_PROGRESS, 1)
    @Transactional
    Optional<StoredResponse> claim(PointRequestCommand command) {
        throw new UnsupportedOperationException("not implemented");
    }
}
