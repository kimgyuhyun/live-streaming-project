package com.livestream.chat;

// nickname과 memberId 중 하나만 온다. duration은 RestrictionDuration의 이름이다.
// enum으로 바로 받으면 Jackson이 숫자 0을 첫 값으로 받아들여, 문자열로 받고 서비스가 확인한다
public record RestrictMemberRequest(String nickname, Long memberId, String duration, String reason) {
}
