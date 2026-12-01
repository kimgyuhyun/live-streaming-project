package com.livestream.donation;

// 돌려줄(또는 재생할) 응답(#74). body는 JSON 문자열 그대로 — 첫 응답과 재생이 같은 바이트다
public record StoredResponse(int status, String body) {
}
