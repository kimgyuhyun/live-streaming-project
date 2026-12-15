package com.livestream.donation;

// 원장과 결제 대조 한 회차 결과. INFO 로그와 같은 값
record LedgerReconcileResult(long accounts, long mismatches, long pendingRequests,
                             long paymentMismatches, long heldMismatches) {

    record ChargeMismatch(String paymentId, PaymentStatus status, Long ledgerSum, Long accountId) {
    }
}
