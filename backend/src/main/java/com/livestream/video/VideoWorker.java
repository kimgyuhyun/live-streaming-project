package com.livestream.video;

import java.time.Instant;
import java.util.Optional;
import org.springframework.stereotype.Component;

@Component
class VideoWorker {
    void runOnce() { throw new UnsupportedOperationException("not implemented"); }
    Optional<Claim> claim(Instant now) { throw new UnsupportedOperationException("not implemented"); }
    void renew(Claim claim) { throw new UnsupportedOperationException("not implemented"); }
}
