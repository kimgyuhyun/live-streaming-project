package com.livestream.video;

import java.nio.file.Path;

interface VideoStore {
    boolean configured();
    void put(String key, Path file);
    long size(String key);
    SignedUrl signGet(String key);
}
