package com.livestream.donation;

// Idempotency-Key 헤더 검사(#74)
public final class PointRequestKeys {

    private PointRequestKeys() {
    }

    // UUID 형식(8-4-4-4-12 16진수)이 아니거나 null·빈 값이면 BusinessException(POINT_REQUEST_KEY_REQUIRED).
    // 돌려주는 값은 소문자로 맞춘 키
    public static String require(String header) {
        throw new UnsupportedOperationException("not implemented");
    }
}
