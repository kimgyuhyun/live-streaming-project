package com.livestream.broadcast;

import com.fasterxml.jackson.annotation.JsonInclude;

// 방송이 있는 카테고리 한 줄(#165). 살아 있는 판이 없으면 viewerCount가 null이고 JSON에서 빠진다
record LiveCategory(long categoryId, String name, @JsonInclude(JsonInclude.Include.NON_NULL) Long viewerCount,
                    long liveCount) {
}
