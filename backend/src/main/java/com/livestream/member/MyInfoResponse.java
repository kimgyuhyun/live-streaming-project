package com.livestream.member;

// 내 정보 조회의 응답(#177). profileImage는 내 채널의 프로필 이미지 이름. 채널이 없거나 올린 것이 없으면 null
public record MyInfoResponse(long id, String email, String nickname, Role role, String profileImage) {
}
