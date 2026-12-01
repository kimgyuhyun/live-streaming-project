package com.livestream.donation;

// 선점에 쓰는 값 묶음(#74). requestKey는 소문자로 맞춘 UUID, fingerprint는 SHA-256 16진수 64자
public record PointRequestCommand(long memberId, String requestKey, PointRequestKind kind, String fingerprint) {
}
