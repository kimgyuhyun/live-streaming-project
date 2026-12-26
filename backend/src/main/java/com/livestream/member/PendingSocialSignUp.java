package com.livestream.member;

import java.io.Serializable;
import java.time.Instant;

// 확인을 마쳤고 닉네임을 기다리는 가입. 세션에 둔다. subject는 회사가 준 회원 번호
record PendingSocialSignUp(SocialProvider provider, String subject, Instant startedAt) implements Serializable {
}
