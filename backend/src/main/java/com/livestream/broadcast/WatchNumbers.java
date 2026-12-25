package com.livestream.broadcast;

import java.util.Optional;

// 시청 주소에 붙은 브라우저 번호(v)와 재생 번호(p)(PRD viewer V9)
record WatchNumbers(String viewer, String play) {

    static Optional<WatchNumbers> from(String query) {
        throw new UnsupportedOperationException("not implemented");
    }
}
