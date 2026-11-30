package com.livestream.donation;

// 후원할 포인트와 메시지. message가 없으면 빈 메시지. 규칙은 DonationService가 검사한다
public record DonationRequest(long amount, String message) {
}
