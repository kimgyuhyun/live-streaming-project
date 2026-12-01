package com.livestream.donation;

import java.time.Duration;
import java.util.List;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

// 보유·적립 포인트와 원장 합 대조(#80, PRD donation 작은 결정 "정합성 대조"). 어긋나면 ERROR로 알리기만 하고 고치지 않는다
// (고치면 원인이 사라진다). 서버 2대가 각자 돌려도 잠금을 잡은 한 대만 본다(PointRequestPurger와 같은 방식)
@Component
class PointLedgerReconciler {

    private static final Logger log = LoggerFactory.getLogger(PointLedgerReconciler.class);

    // 회차 잠금(SET NX). 풀지 않는다 — 다 본 뒤 풀면 다른 서버가 같은 회차에 또 돈다. TTL은 주기보다 짧게
    static final String RECENT_LOCK_KEY = "point-ledger:reconcile:recent:lock";
    static final String ALL_LOCK_KEY = "point-ledger:reconcile:all:lock";
    private static final Duration RECENT_LOCK_TTL = Duration.ofMinutes(50);
    private static final Duration ALL_LOCK_TTL = Duration.ofHours(23);

    private final PointMapper pointMapper;
    private final PointRequestMapper pointRequestMapper;
    private final StringRedisTemplate redis;

    PointLedgerReconciler(PointMapper pointMapper, PointRequestMapper pointRequestMapper, StringRedisTemplate redis) {
        this.pointMapper = pointMapper;
        this.pointRequestMapper = pointRequestMapper;
        this.redis = redis;
    }

    // 최근 70분 안에 원장이 움직인 계정. 잠금을 못 잡으면 empty
    Optional<LedgerReconcileResult> reconcileRecent() {
        return reconcile(RECENT_LOCK_KEY, RECENT_LOCK_TTL, true, "recent");
    }

    // 전체 계정(오래 안 움직인 계정을 SQL로 고친 것까지). 잠금을 못 잡으면 empty
    Optional<LedgerReconcileResult> reconcileAll() {
        return reconcile(ALL_LOCK_KEY, ALL_LOCK_TTL, false, "all");
    }

    private Optional<LedgerReconcileResult> reconcile(String lockKey, Duration lockTtl, boolean recentOnly, String scope) {
        if (!Boolean.TRUE.equals(redis.opsForValue().setIfAbsent(lockKey, "1", lockTtl))) {
            return Optional.empty();
        }
        List<LedgerMismatch> mismatches = pointMapper.findLedgerMismatches(recentOnly);
        for (LedgerMismatch mismatch : mismatches) {
            log.error("POINT_LEDGER_MISMATCH accountId={} balance={} ledgerSum={}",
                    mismatch.accountId(), mismatch.balance(), mismatch.ledgerSum());
        }
        LedgerReconcileResult result = new LedgerReconcileResult(pointMapper.countLedgerAccounts(recentOnly),
                mismatches.size(), pointRequestMapper.countAll());
        log.info("원장 대조 scope={} accounts={} mismatches={} pendingRequests={}",
                scope, result.accounts(), result.mismatches(), result.pendingRequests());
        return Optional.of(result);
    }
}
