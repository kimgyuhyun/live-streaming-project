package com.livestream.video;

import com.livestream.member.LoginMember;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
class ReplayChatController {
    private final ReplayChatService service;

    ReplayChatController(ReplayChatService service) {
        this.service = service;
    }

    @GetMapping("/api/videos/{videoId}/chat")
    ResponseEntity<ReplayChatPage> chat(@PathVariable long videoId, @AuthenticationPrincipal LoginMember member,
                                        @RequestParam(defaultValue = "0") long fromMs,
                                        @RequestParam(defaultValue = "false") boolean withBefore) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(service.chat(videoId, member == null ? null : member.id(), fromMs, withBefore));
    }
}
