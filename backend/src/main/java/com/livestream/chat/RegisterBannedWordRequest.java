package com.livestream.chat;

import jakarta.validation.constraints.NotBlank;

// 전각 공백과 보이는 글자 수는 애노테이션으로 가릴 수 없어 서비스가 확인한다
record RegisterBannedWordRequest(@NotBlank(message = "입력값이 올바르지 않습니다") String word) {
}
