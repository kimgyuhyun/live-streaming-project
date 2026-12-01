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
        StoredResponse response = new StoredResponse(201, toJson(work.get()));
        pointRequestMapper.markDone(memberId, requestKey, response.status(), response.body());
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
