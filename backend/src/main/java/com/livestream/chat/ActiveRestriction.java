package com.livestream.chat;

import java.time.OffsetDateTime;

// 지금 걸린 활동 제한 하나. expiresAt이 null이면 영구다
record ActiveRestriction(long memberId, OffsetDateTime expiresAt) {

    String message() {
        throw new UnsupportedOperationException("not implemented");
    }
}
