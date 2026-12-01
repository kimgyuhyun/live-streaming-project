package com.livestream.donation;

// 같은 키로 온 요청이 같은 내용인지 가르는 지문(#74, PRD D2)
public final class RequestFingerprint {

    private RequestFingerprint() {
    }

    // SHA-256(경로 + "\n" + 정규화한 본문) 16진수 64자
    public static String of(String path, String canonicalBody) {
        throw new UnsupportedOperationException("not implemented");
    }
}
