package com.livestream.video;

import java.nio.file.Path;

interface VideoStore {
    boolean configured();
    void put(String key, Path file);
    void delete(String key);
    java.util.Map<String, java.time.Instant> list();
    long size(String key);
    SignedUrl signGet(String key);
}
