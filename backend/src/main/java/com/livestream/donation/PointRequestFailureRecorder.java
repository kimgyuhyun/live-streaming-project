package com.livestream.donation;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.livestream.common.error.BusinessException;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

// 3. 실패 저장 — 짧은 트랜잭션(#74, PRD D2)
@Component
class PointRequestFailureRecorder {

    private final PointRequestMapper pointRequestMapper;
    private final ObjectMapper objectMapper;

    PointRequestFailureRecorder(PointRequestMapper pointRequestMapper, ObjectMapper objectMapper) {
        this.pointRequestMapper = pointRequestMapper;
        this.objectMapper = objectMapper;
    }

    @Transactional
    StoredResponse record(long memberId, String requestKey, BusinessException failure) {
        throw new UnsupportedOperationException("not implemented");
    }
}
