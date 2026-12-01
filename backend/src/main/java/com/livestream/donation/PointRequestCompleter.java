package com.livestream.donation;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.function.Supplier;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

// 2. 본 처리 — 돈 이동과 DONE·201 응답 저장이 한 트랜잭션(#74, PRD D2)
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
        throw new UnsupportedOperationException("not implemented");
    }
}
