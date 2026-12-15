package com.livestream.donation;

// 원장 대조 한 회차 결과(#80). INFO 로그와 같은 값
record LedgerReconcileResult(long accounts, long mismatches, long pendingRequests,
                             long paymentMismatches, long heldMismatches) {

    LedgerReconcileResult(long accounts, long mismatches, long pendingRequests) {
        this(accounts, mismatches, pendingRequests, 0, 0);
    }

    public long paymentMismatches() {
        throw new UnsupportedOperationException("not implemented");
    }

    public long heldMismatches() {
        throw new UnsupportedOperationException("not implemented");
    }

    record ChargeMismatch(String paymentId, PaymentStatus status, Long ledgerSum, Long accountId) {
    }
}
