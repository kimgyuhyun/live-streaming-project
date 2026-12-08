package com.livestream.broadcast;

import com.livestream.member.LoginMember;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
class StudioLiveAnalyticsController {

    private final StudioLiveAnalyticsService service;

    StudioLiveAnalyticsController(StudioLiveAnalyticsService service) {
        this.service = service;
    }

    @GetMapping("/api/studio/analytics/live")
    LiveAnalyticsResponse liveAnalytics(@AuthenticationPrincipal LoginMember member,
                                        @RequestParam(name = "from", required = false) String from,
                                        @RequestParam(name = "to", required = false) String to) {
        return service.liveAnalytics(member.id(), LiveAnalyticsPeriod.of(from, to));
    }
}
