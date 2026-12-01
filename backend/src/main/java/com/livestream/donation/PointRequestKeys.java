package com.livestream.donation;

import com.livestream.common.error.BusinessException;
import com.livestream.common.error.ErrorCode;
import java.util.Locale;
import java.util.regex.Pattern;

// Idempotency-Key 헤더 검사(#74)
public final class PointRequestKeys {

    public static final String HEADER = "Idempotency-Key";

    // java.util.UUID.fromString은 "1-1-1-1-1"도 받아서 자리 수까지 정규식으로 본다
    private static final Pattern UUID_FORM =
            Pattern.compile("[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}");

    private PointRequestKeys() {
    }

    // UUID 형식(8-4-4-4-12 16진수)이 아니거나 null·빈 값이면 BusinessException(POINT_REQUEST_KEY_REQUIRED).
    // 돌려주는 값은 소문자로 맞춘 키
    public static String require(String header) {
        if (header == null || !UUID_FORM.matcher(header).matches()) {
            throw new BusinessException(ErrorCode.POINT_REQUEST_KEY_REQUIRED);
        }
        return header.toLowerCase(Locale.ROOT);
    }
}
