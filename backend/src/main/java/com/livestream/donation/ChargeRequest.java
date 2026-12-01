package com.livestream.donation;

// 충전할 포인트. 규칙(1,000~100,000, 1,000 단위)은 PointService가 검사한다
public record ChargeRequest(long amount) {

    // 지문에 넣는 본문(#74). 필드 순서를 고정한다
    public String canonical() {
        throw new UnsupportedOperationException("not implemented");
    }
}
