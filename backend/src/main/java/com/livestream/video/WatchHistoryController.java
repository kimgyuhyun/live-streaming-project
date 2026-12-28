package com.livestream.video;

import com.livestream.member.LoginMember;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.PositiveOrZero;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/me/watch-history")
class WatchHistoryController {
    private final WatchHistoryService service;

    WatchHistoryController(WatchHistoryService service) {
        this.service = service;
    }

    record Position(@NotNull @PositiveOrZero Integer positionSeconds) {}

    @GetMapping
    HistoryPage list(@AuthenticationPrincipal LoginMember member, @RequestParam(defaultValue = "0") int offset) {
        return service.list(member.id(), offset);
    }

    @PutMapping("/{videoId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void save(@AuthenticationPrincipal LoginMember member, @PathVariable long videoId,
              @Valid @RequestBody Position position) {
        service.save(member.id(), videoId, position.positionSeconds());
    }

    @DeleteMapping("/{videoId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void remove(@AuthenticationPrincipal LoginMember member, @PathVariable long videoId) {
        service.remove(member.id(), videoId);
    }

    @DeleteMapping
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void clear(@AuthenticationPrincipal LoginMember member) {
        service.clear(member.id());
    }
}
