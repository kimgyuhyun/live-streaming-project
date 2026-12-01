package com.livestream.donation;

import com.livestream.common.text.MessageText;

// 후원할 포인트와 메시지. message가 없으면 빈 메시지. 규칙은 DonationService가 검사한다
public record DonationRequest(long amount, String message) {

    // 지문에 넣는 본문(#74). 필드 순서를 고정하고 메시지는 정리한 뒤의 것
    public String canonical() {
        return "amount=" + amount + "\nmessage=" + MessageText.normalize(message == null ? "" : message);
    }
}
