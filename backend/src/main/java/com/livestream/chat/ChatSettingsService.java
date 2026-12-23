package com.livestream.chat;

import org.springframework.stereotype.Service;

@Service
class ChatSettingsService {

    ChatSettings get(long memberId) {
        throw new UnsupportedOperationException("not implemented");
    }

    ChatSettings updateAudience(long memberId, Audience audience) {
        throw new UnsupportedOperationException("not implemented");
    }

    ChatSettings updateSlowMode(long memberId, boolean enabled, int seconds) {
        throw new UnsupportedOperationException("not implemented");
    }
}
