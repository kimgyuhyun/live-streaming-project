package com.livestream.donation;

// 충전할 포인트. 규칙(1,000~100,000, 1,000 단위)은 PointService가 검사한다
public record ChargeRequest(long amount) {
}
