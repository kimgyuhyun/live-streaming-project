package com.livestream.donation;

import com.livestream.member.LoginMember;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/me/points")
class PointHistoryController {

    private final PointHistoryService history;

    PointHistoryController(PointHistoryService history) {
        this.history = history;
    }

    @GetMapping("/charges")
    HistoryPage<ChargeHistoryItem> charges(@AuthenticationPrincipal LoginMember member,
                                          @RequestParam int year,
                                          @RequestParam int month,
                                          @RequestParam(required = false) String cursor) {
        return history.charges(member.id(), HistoryPeriod.of(year, month, null), HistoryPeriod.ChargeCursor.parse(cursor));
    }

    @GetMapping("/donations")
    HistoryPage<DonationHistoryItem> donations(@AuthenticationPrincipal LoginMember member,
                                              @RequestParam int year,
                                              @RequestParam int month,
                                              @RequestParam(required = false) Long beforeId) {
        return history.donations(member.id(), HistoryPeriod.of(year, month, beforeId));
    }
}
