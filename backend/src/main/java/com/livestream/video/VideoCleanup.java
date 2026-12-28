package com.livestream.video;

import java.time.Instant;
import org.springframework.stereotype.Service;

@Service
class VideoCleanup {
    void delete(Claim claim) {
        throw new UnsupportedOperationException("not implemented");
    }

    void sweep(Instant now) {
        throw new UnsupportedOperationException("not implemented");
    }
}
