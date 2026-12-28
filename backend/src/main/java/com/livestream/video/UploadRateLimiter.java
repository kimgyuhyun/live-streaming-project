package com.livestream.video;

import java.util.Optional;
import org.springframework.stereotype.Component;

@Component
class UploadRateLimiter {
    Optional<String> acquire(long channelId) {
        throw new UnsupportedOperationException("not implemented");
    }

    void release(long channelId, String token) {
        throw new UnsupportedOperationException("not implemented");
    }
}
