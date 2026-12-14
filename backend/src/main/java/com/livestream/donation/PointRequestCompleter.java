package com.livestream.donation;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.function.Supplier;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

// 2. 본 처리 — 돈 이동과 DONE·201 응답 저장이 한 트랜잭션(#74, PRD D2). 같은 트랜잭션이라 "처리됐는데 기록 없음"이 없다.
// work(PointService.charge·DonationService.donate)는 @Transactional(REQUIRED)이라 이 트랜잭션에 합류한다
@Component
class PointRequestCompleter {

    private final PointRequestMapper pointRequestMapper;
    private final ObjectMapper objectMapper;

    PointRequestCompleter(PointRequestMapper pointRequestMapper, ObjectMapper objectMapper) {
        this.pointRequestMapper = pointRequestMapper;
        this.objectMapper = objectMapper;
    }

    @Transactional
    StoredResponse complete(long memberId, String requestKey, Supplier<?> work) {
        return complete(memberId, requestKey, work, 201);
    }

    @Transactional
    StoredResponse completeCancellation(long memberId, String requestKey, Supplier<?> work) {
        return complete(memberId, requestKey, work, 200);
    }

    private StoredResponse complete(long memberId, String requestKey, Supplier<?> work, int status) {
        StoredResponse response = new StoredResponse(status, toJson(work.get()));
        // 0행이면 다른 요청이 같은 키를 먼저 끝냈다. 던져서 이 돈 이동을 롤백한다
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
