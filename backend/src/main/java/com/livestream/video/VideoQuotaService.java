package com.livestream.video;

import org.springframework.stereotype.Service;

@Service
class VideoQuotaService {
    boolean reserveRecording(long broadcastId) {
        throw new UnsupportedOperationException("not implemented");
    }

    boolean reserveReplay(Claim claim, long bytes) {
        throw new UnsupportedOperationException("not implemented");
    }
}
