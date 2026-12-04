package com.livestream.broadcast;

import java.nio.file.Path;
import java.time.Instant;
import java.util.Optional;
import java.util.Set;

class ThumbnailFiles {

    ThumbnailFiles(Path directory) {
    }

    Optional<Instant> lastModified(long channelId) {
        throw new UnsupportedOperationException("not implemented");
    }

    boolean replace(long channelId, FrameWriter writer) {
        throw new UnsupportedOperationException("not implemented");
    }

    void delete(long channelId) {
        throw new UnsupportedOperationException("not implemented");
    }

    void deleteOffline(Set<Long> liveChannelIds) {
        throw new UnsupportedOperationException("not implemented");
    }

    interface FrameWriter {
        boolean write(Path temporaryFile);
    }
}
