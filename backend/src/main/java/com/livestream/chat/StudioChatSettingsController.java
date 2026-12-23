package com.livestream.chat;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/studio/chat-settings")
class StudioChatSettingsController {

    @GetMapping
    ChatSettings get() {
        throw new UnsupportedOperationException("not implemented");
    }

    @PutMapping("/audience")
    ChatSettings updateAudience() {
        throw new UnsupportedOperationException("not implemented");
    }

    @PutMapping("/slow-mode")
    ChatSettings updateSlowMode() {
        throw new UnsupportedOperationException("not implemented");
    }
}
