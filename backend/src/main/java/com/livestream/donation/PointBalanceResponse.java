package com.livestream.donation;

// 내 보유 포인트(GET /api/me/points). 계정 행이 없으면 0
public record PointBalanceResponse(long balance) {
}
