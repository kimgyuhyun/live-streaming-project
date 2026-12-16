package com.livestream.donation;

import java.util.Arrays;
import java.util.List;
import java.util.Map;

enum PaymentMethod {
    KAKAOPAY, TOSSPAYMENTS, NICEPAYMENTS;

    static List<PaymentMethod> available(String apiSecret, Map<PaymentMethod, String> channelKeys) {
        if (apiSecret.isBlank()) {
            return List.of();
        }
        return Arrays.stream(values())
                .filter(method -> !channelKeys.getOrDefault(method, "").isBlank())
                .toList();
    }
}
