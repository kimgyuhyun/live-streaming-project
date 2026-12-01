package com.livestream.donation;

// 원장 대조 한 회차 결과(#80). INFO 로그와 같은 값
record LedgerReconcileResult(long accounts, long mismatches, long pendingRequests) {
}
