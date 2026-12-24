package com.livestream.notification;

import com.livestream.member.LoginMember;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import java.util.List;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/me/notifications")
class NotificationController {
    private final NotificationService service;

    NotificationController(NotificationService service) {
        this.service = service;
    }

    @GetMapping
    NotificationPage list(@AuthenticationPrincipal LoginMember member, @RequestParam(required = false) Long before) {
        return service.list(member.id(), before);
    }

    @GetMapping("/unread")
    UnreadResponse unread(@AuthenticationPrincipal LoginMember member) {
        return service.unread(member.id());
    }

    record ReadRequest(@NotEmpty List<@NotNull @Positive Long> broadcastIds) {
    }

    @PutMapping("/read")
    ReadResponse markRead(@AuthenticationPrincipal LoginMember member, @Valid @RequestBody ReadRequest request) {
        return service.markRead(member.id(), request.broadcastIds());
    }
}
