package com.livestream.donation;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;

// 같은 키로 온 요청이 같은 내용인지 가르는 지문(#74, PRD D2)
public final class RequestFingerprint {

    private RequestFingerprint() {
    }

    // SHA-256(경로 + "\n" + 정규화한 본문) 16진수 64자
    public static String of(String path, String canonicalBody) {
        try {
            MessageDigest sha256 = MessageDigest.getInstance("SHA-256");
            byte[] digest = sha256.digest((path + "\n" + canonicalBody).getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException e) {
            // 모든 JDK가 SHA-256을 갖고 있다(Java SE 표준 알고리즘)
            throw new IllegalStateException(e);
        }
    }
}
