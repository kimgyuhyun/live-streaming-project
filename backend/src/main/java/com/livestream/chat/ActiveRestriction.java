package com.livestream.chat;

import com.livestream.common.error.ErrorCode;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;

// 지금 걸린 활동 제한 하나. expiresAt이 null이면 영구다
public record ActiveRestriction(long memberId, OffsetDateTime expiresAt) {

    private static final ZoneId KOREA = ZoneId.of("Asia/Seoul");
    private static final DateTimeFormatter END = DateTimeFormatter.ofPattern("M월 d일 HH:mm");

    // 채팅과 후원이 같은 문구를 보낸다(사양 6절의 표)
    public String message() {
        String permanent = ErrorCode.CHANNEL_RESTRICTED.getMessage();
        return expiresAt == null ? permanent
                : END.format(expiresAt.atZoneSameInstant(KOREA)) + "까지 " + permanent;
    }

    public ChannelRestrictedException rejection() {
        return new ChannelRestrictedException(message());
    }
}
