package com.livestream.donation;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.databind.JsonNode;

record StartPaymentRequest(long amount, PaymentMethod method) {

    @JsonCreator
    static StartPaymentRequest fromJson(@JsonProperty("amount") JsonNode amount,
                                        @JsonProperty("method") JsonNode method) {
        if (amount == null || !amount.isIntegralNumber() || !amount.canConvertToLong()
                || method == null || !method.isTextual()) {
            throw new IllegalArgumentException("amount and method are required");
        }
        return new StartPaymentRequest(amount.longValue(), PaymentMethod.valueOf(method.textValue()));
    }

    String canonical() {
        return amount + "\n" + method.name();
    }
}
