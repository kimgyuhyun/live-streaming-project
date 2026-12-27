package com.livestream.video;

import java.nio.file.Path;
import org.springframework.stereotype.Component;

@Component
class VideoStore {
    void put(String key, Path file) { throw new UnsupportedOperationException("not implemented"); }
    long size(String key) { throw new UnsupportedOperationException("not implemented"); }
    SignedUrl signGet(String key) { throw new UnsupportedOperationException("not implemented"); }
    boolean configured() { throw new UnsupportedOperationException("not implemented"); }
}
