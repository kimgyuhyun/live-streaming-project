package com.livestream.member;

import java.time.Instant;

// 연결·해제 전에 본인인지 확인하는 값(PRD member M5). loggedInAt은 세션에 둔 로그인 시각이고 없으면 null
record IdentityProof(String currentPassword, Instant loggedInAt, String clientIp) {
}
