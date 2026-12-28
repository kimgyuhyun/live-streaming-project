package com.livestream.video;

import com.livestream.member.LoginMember;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/studio/videos")
class StudioVideoController {
    private final StudioVideoService service;

    StudioVideoController(StudioVideoService service) {
        this.service = service;
    }

    @GetMapping
    StudioVideoPage list(@AuthenticationPrincipal LoginMember member, @RequestParam(defaultValue = "0") int offset) {
        return service.list(member.id(), offset);
    }

    @PatchMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void edit(@AuthenticationPrincipal LoginMember member, @PathVariable long id, @RequestBody VideoPatch patch) {
        service.edit(member.id(), id, patch);
    }

    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void delete(@AuthenticationPrincipal LoginMember member, @PathVariable long id) {
        service.delete(member.id(), id);
    }

    @PostMapping("/{id}/retry")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void retry(@AuthenticationPrincipal LoginMember member, @PathVariable long id) {
        service.retry(member.id(), id);
    }
}
