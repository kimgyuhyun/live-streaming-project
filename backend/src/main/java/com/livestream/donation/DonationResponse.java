package com.livestream.donation;

// 후원 결과. 화면이 보유 포인트를 다시 읽지 않고 balance로 바로 고친다(PRD 작은 결정)
public record DonationResponse(long donationId, long amount, long balance) {
}
