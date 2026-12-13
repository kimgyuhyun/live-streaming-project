package com.livestream.donation;

import java.time.LocalDateTime;
import java.util.function.LongSupplier;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

@Component
class ChargePaymentRechecker {

    ChargePaymentRechecker(ChargePaymentMapper payments, PaymentService confirmation, StringRedisTemplate redis) {
    }

    void recheck(LocalDateTime now) {
        throw new UnsupportedOperationException("not implemented");
    }

    void recheck(LocalDateTime now, LongSupplier nanoTime) {
        throw new UnsupportedOperationException("not implemented");
    }
}
