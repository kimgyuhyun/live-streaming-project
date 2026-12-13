package com.livestream.donation;

record StartPaymentResponse(String paymentId, long amount, String orderName, String storeId, String channelKey) {
}
