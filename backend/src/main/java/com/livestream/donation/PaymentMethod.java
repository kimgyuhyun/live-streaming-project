package com.livestream.donation;

import java.util.List;

enum PaymentMethod {
    KAKAOPAY, TOSSPAYMENTS, NICEPAYMENTS;

    static List<PaymentMethod> available(String apiSecret, String kakaoChannelKey) {
        return apiSecret.isBlank() || kakaoChannelKey.isBlank() ? List.of() : List.of(KAKAOPAY);
    }
}
