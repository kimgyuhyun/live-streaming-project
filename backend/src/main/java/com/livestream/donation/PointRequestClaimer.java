package com.livestream.donation;

import com.livestream.common.error.BusinessException;
import com.livestream.common.error.ErrorCode;
import com.livestream.common.error.RetryLaterException;
import java.util.Optional;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

// 1. 선점 — 짧은 트랜잭션(#74, PRD D2). 판정은 (member_id, request_key) 유니크 INSERT가 한다.
// "조회해서 없으면 처리"는 동시에 온 같은 요청이 모두 "없음"을 보고 각자 처리한다(issue-74.md 방어 전 재현)
@Component
class PointRequestClaimer {

    static final long RETRY_AFTER_SECONDS = 1;

    private final PointRequestMapper pointRequestMapper;

    PointRequestClaimer(PointRequestMapper pointRequestMapper) {
        this.pointRequestMapper = pointRequestMapper;
    }

    // 비어 있으면 처리권을 얻었다(새로 선점했거나 만료된 PROCESSING을 넘겨받음). 값이 있으면 재생할 응답
    @Transactional
    Optional<StoredResponse> claim(PointRequestCommand command) {
        try {
            pointRequestMapper.insertProcessing(command);
            return Optional.empty();
        } catch (DuplicateKeyException alreadyClaimed) {
            return claimExisting(command);
        }
    }

    // 유니크 위반 뒤 기존 행을 읽는다. 지우기가 그 사이 지웠으면(24시간 지난 키) 행이 없다 — 처리 중과 같이 다시 보내게 한다
    private Optional<StoredResponse> claimExisting(PointRequestCommand command) {
        PointRequest existing = pointRequestMapper.findByKey(command.memberId(), command.requestKey())
                .orElseThrow(PointRequestClaimer::inProgress);
        if (!existing.fingerprint().equals(command.fingerprint())) {
            throw new BusinessException(ErrorCode.POINT_REQUEST_KEY_REUSED);
        }
        if ("DONE".equals(existing.status())) {
            return Optional.of(new StoredResponse(existing.responseStatus(), existing.responseBody()));
        }
        // 만료 전이거나, 만료됐지만 다른 요청이 먼저 넘겨받았다(조건부 UPDATE 0행)
        if (!existing.expired()
                || pointRequestMapper.takeOverExpired(command.memberId(), command.requestKey()) != 1) {
            throw inProgress();
        }
        return Optional.empty();
    }

    private static RetryLaterException inProgress() {
        return new RetryLaterException(ErrorCode.POINT_REQUEST_IN_PROGRESS, RETRY_AFTER_SECONDS);
    }
}
