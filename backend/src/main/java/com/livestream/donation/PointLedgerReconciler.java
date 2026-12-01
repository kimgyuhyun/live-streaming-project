package com.livestream.donation;

import java.util.Optional;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

// 보유·적립 포인트와 원장 합 대조(#80, PRD donation 작은 결정 "정합성 대조")
@Component
class PointLedgerReconciler {

    static final String RECENT_LOCK_KEY = "point-ledger:reconcile:recent:lock";
    static final String ALL_LOCK_KEY = "point-ledger:reconcile:all:lock";

    private final PointMapper pointMapper;
    private final PointRequestMapper pointRequestMapper;
    private final StringRedisTemplate redis;

    PointLedgerReconciler(PointMapper pointMapper, PointRequestMapper pointRequestMapper, StringRedisTemplate redis) {
        this.pointMapper = pointMapper;
        this.pointRequestMapper = pointRequestMapper;
        this.redis = redis;
    }

    Optional<LedgerReconcileResult> reconcileRecent() {
        throw new UnsupportedOperationException("not implemented");
    }

    Optional<LedgerReconcileResult> reconcileAll() {
        throw new UnsupportedOperationException("not implemented");
    }
}
