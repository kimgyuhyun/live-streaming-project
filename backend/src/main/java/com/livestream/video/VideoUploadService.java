package com.livestream.video;

import java.time.Instant;
import org.springframework.stereotype.Service;

@Service
class VideoUploadService {
    UploadTicket start(long memberId, UploadRequest request) {
        throw new UnsupportedOperationException("not implemented");
    }

    void complete(long memberId, long videoId) {
        throw new UnsupportedOperationException("not implemented");
    }

    void expireUploads(Instant now) {
        throw new UnsupportedOperationException("not implemented");
    }
}
