package com.livestream.channel;

import java.nio.file.Path;
import java.time.Instant;
import java.util.List;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

@Component
class ChannelImageFiles {

    private final Path directory;

    @Autowired
    ChannelImageFiles() {
        this(Path.of("/channel-images"));
    }

    ChannelImageFiles(Path directory) {
        this.directory = directory;
    }

    String save(byte[] jpeg) {
        throw new UnsupportedOperationException("not implemented");
    }

    List<String> findCreatedBefore(Instant cutoff) {
        throw new UnsupportedOperationException("not implemented");
    }

    void delete(String fileName) {
        throw new UnsupportedOperationException("not implemented");
    }
}
