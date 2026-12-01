package com.livestream.donation;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.livestream.common.error.BusinessException;
import com.livestream.common.error.ErrorResponse;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

// 3. 실패 저장 — 짧은 트랜잭션(#74, PRD D2). 본 처리가 업무 오류로 롤백된 뒤 그 실패 응답을 DONE으로 남긴다.
// 같은 키로 다시 오면 같은 실패를 재생한다(사양 8절 "처음이 실패였으면 같은 실패")
@Component
class PointRequestFailureRecorder {

    private final PointRequestMapper pointRequestMapper;
    private final ObjectMapper objectMapper;

    PointRequestFailureRecorder(PointRequestMapper pointRequestMapper, ObjectMapper objectMapper) {
        this.pointRequestMapper = pointRequestMapper;
        this.objectMapper = objectMapper;
    }

    // 본문은 GlobalExceptionHandler가 업무 오류에 보내는 것과 같은 {code, message}
    @Transactional
    StoredResponse record(long memberId, String requestKey, BusinessException failure) {
        StoredResponse response = new StoredResponse(failure.getCode().getStatus().value(),
                toJson(new ErrorResponse(failure.getCode().name(), failure.getMessage())));
        // 0행이면 다른 요청이 같은 키를 먼저 끝냈다. 그 결과를 이 실패로 덮지 않는다
        if (pointRequestMapper.markDone(memberId, requestKey, response.status(), response.body()) == 0) {
            throw new PointRequestAlreadyDoneException();
        }
        return response;
    }

    private String toJson(Object body) {
        try {
            return objectMapper.writeValueAsString(body);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException(e);
        }
    }
}
