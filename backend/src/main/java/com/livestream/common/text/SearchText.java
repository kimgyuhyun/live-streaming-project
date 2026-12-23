package com.livestream.common.text;

import com.livestream.common.error.BusinessException;
import com.livestream.common.error.ErrorCode;
import java.util.regex.Pattern;

// 방송 검색과 채널 검색이 같이 쓰는 검색어 규칙
public final class SearchText {

    private static final int MAX_QUERY_LENGTH = 30;
    // 브라우저의 String.trim()이 지우는 앞뒤 공백과 같다
    private static final String WHITESPACE = "[\\s\\p{Z}\\uFEFF]";
    private static final Pattern EDGE_WHITESPACE =
            Pattern.compile("\\A" + WHITESPACE + "+|(?<!" + WHITESPACE + ")" + WHITESPACE + "+\\z");

    private SearchText() {
    }

    public static String trim(String text) {
        return EDGE_WHITESPACE.matcher(text).replaceAll("");
    }

    public static String requireQuery(String q) {
        String query = q == null ? "" : trim(q);
        if (query.isEmpty() || query.length() > MAX_QUERY_LENGTH) {
            throw new BusinessException(ErrorCode.INVALID_INPUT);
        }
        return query;
    }
}
