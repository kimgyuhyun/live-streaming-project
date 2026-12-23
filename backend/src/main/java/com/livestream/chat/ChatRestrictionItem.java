package com.livestream.chat;

import java.time.OffsetDateTime;

// 활동 제한 목록 한 줄. expiresAt이 null이면 영구다
public record ChatRestrictionItem(long memberId, String nickname, String reason,
                                  OffsetDateTime restrictedAt, OffsetDateTime expiresAt) {
}
