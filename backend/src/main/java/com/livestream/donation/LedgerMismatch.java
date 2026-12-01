package com.livestream.donation;

// 계정 잔액과 원장 합이 어긋난 계정 한 줄(#80, PointMapper.findLedgerMismatches)
public record LedgerMismatch(long accountId, long balance, long ledgerSum) {
}
