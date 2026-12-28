package com.livestream.video;

import java.nio.file.Path;

interface VideoStore {
    boolean configured();
    void put(String key, Path file);
    default void delete(String key) {
        throw new UnsupportedOperationException("not implemented");
    }
    default java.util.Map<String, java.time.Instant> list() {
        throw new UnsupportedOperationException("not implemented");
    }
    long size(String key);
    SignedUrl signGet(String key);
}
