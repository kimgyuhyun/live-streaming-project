package com.livestream.video;

import java.util.List;
import org.springframework.stereotype.Service;

@Service
class ChatArchive {
    void save(long videoId, List<StoredChat> messages) {
        throw new UnsupportedOperationException("not implemented");
    }

    void delete(long videoId) {
        throw new UnsupportedOperationException("not implemented");
    }
}
