package com.livestream.donation;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executors;
import java.util.function.BooleanSupplier;
import java.util.function.LongSupplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

@Component
class ChargePaymentRechecker {

    private static final Logger log = LoggerFactory.getLogger(ChargePaymentRechecker.class);
    private static final String LOCK_KEY = "charge-payment:recheck:lock";
    private static final Duration LOCK_TTL = Duration.ofSeconds(55);
    private static final long ROUND_NANOS = Duration.ofSeconds(45).toNanos();
    private static final int GROUP_SIZE = 10;

    private final ChargePaymentMapper payments;
    private final PaymentService confirmation;
    private final StringRedisTemplate redis;

    ChargePaymentRechecker(ChargePaymentMapper payments, PaymentService confirmation, StringRedisTemplate redis) {
        this.payments = payments;
        this.confirmation = confirmation;
        this.redis = redis;
    }

    void recheck(LocalDateTime now) {
        recheck(now, System::nanoTime);
    }

    void recheck(LocalDateTime now, LongSupplier nanoTime) {
        long started = nanoTime.getAsLong();
        if (!Boolean.TRUE.equals(redis.opsForValue().setIfAbsent(LOCK_KEY, UUID.randomUUID().toString(), LOCK_TTL))) {
            return;
        }
        // 잠금을 풀면 같은 분의 다른 인스턴스가 시작할 수 있으므로 TTL까지 둔다.
        List<RecheckCandidate> candidates = payments.findRecheckCandidates(now);
        BooleanSupplier withinDeadline = () -> nanoTime.getAsLong() - started < ROUND_NANOS;
        try (var executor = Executors.newFixedThreadPool(GROUP_SIZE)) {
            for (int start = 0; start < candidates.size() && withinDeadline.getAsBoolean();
                    start += GROUP_SIZE) {
                int end = Math.min(start + GROUP_SIZE, candidates.size());
                List<CompletableFuture<Void>> group = new ArrayList<>(end - start);
                for (RecheckCandidate candidate : candidates.subList(start, end)) {
                    group.add(CompletableFuture.runAsync(() -> {
                        if (withinDeadline.getAsBoolean()) {
                            recheckPayment(candidate, now, withinDeadline);
                        }
                    }, executor));
                }
                CompletableFuture.allOf(group.toArray(CompletableFuture[]::new)).join();
            }
        }
    }

    private void recheckPayment(RecheckCandidate candidate, LocalDateTime now, BooleanSupplier withinDeadline) {
        String id = candidate.paymentId();
        try {
            var payment = payments.find(id);
            if (payment.isEmpty() || !withinDeadline.getAsBoolean()) {
                return;
            }
            GatewayPayment.Status observed;
            try {
                observed = confirmation.recheck(payment.get(), now, withinDeadline).orElse(GatewayPayment.Status.READY);
            } catch (PaymentGatewayException unavailable) {
                observed = GatewayPayment.Status.UNKNOWN;
            }
            payments.markRechecked(id, now);

            boolean unstarted = observed == GatewayPayment.Status.READY
                    && !candidate.createdAt().isAfter(now.minusMinutes(30));
            boolean unresolved = (observed == GatewayPayment.Status.PENDING || observed == GatewayPayment.Status.UNKNOWN)
                    && !candidate.createdAt().isAfter(now.minusDays(1));
            if (!unstarted && !unresolved) {
                return;
            }
            int expired = payments.expireReady(id, now);
            if (unresolved && expired > 0) {
                log.error("Payment {} expired after 24 hours without a definitive gateway status", id);
            }
        } catch (RuntimeException e) {
            log.warn("Payment {} recheck failed cause={}", id, e.getClass().getSimpleName());
        }
    }
}
