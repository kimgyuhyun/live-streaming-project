package com.livestream.donation;

import java.util.List;

record HistoryPage<T>(List<T> items, boolean hasMore) {

    private static final int PAGE_SIZE = 20;

    // 쿼리에서 한 건 더 읽어 다음 페이지가 있는지 판정한다.
    static <T> HistoryPage<T> from(List<T> rows) {
        return new HistoryPage<>(rows.stream().limit(PAGE_SIZE).toList(), rows.size() > PAGE_SIZE);
    }
}
