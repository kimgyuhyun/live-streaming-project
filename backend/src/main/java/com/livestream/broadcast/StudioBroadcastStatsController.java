package com.livestream.broadcast;

import com.fasterxml.jackson.databind.node.NullNode;
import com.livestream.member.LoginMember;
import org.springframework.http.MediaType;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
class StudioBroadcastStatsController {

    private final StudioBroadcastStatsService service;

    StudioBroadcastStatsController(StudioBroadcastStatsService service) {
        this.service = service;
    }

    @GetMapping(value = "/api/studio/broadcast/stats", produces = MediaType.APPLICATION_JSON_VALUE)
    Object stats(@AuthenticationPrincipal LoginMember member) {
        BroadcastStats stats = service.stats(member.id());
        return stats == null ? NullNode.getInstance() : stats;
    }
}
