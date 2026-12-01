package com.livestream.donation;

import com.livestream.member.LoginMember;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/studio")
class StudioRevenueController {

    private final StudioRevenueService revenue;

    StudioRevenueController(StudioRevenueService revenue) {
        this.revenue = revenue;
    }

    @GetMapping("/earnings")
    EarningsResponse earnings(@AuthenticationPrincipal LoginMember member) {
        return revenue.earnings(member.id());
    }

    @GetMapping("/broadcast/donation-summary")
    Object donationSummary(@AuthenticationPrincipal LoginMember member) {
        throw new UnsupportedOperationException("not implemented");
    }

    @GetMapping("/donations")
    HistoryPage<ReceivedDonationItem> donations(@AuthenticationPrincipal LoginMember member,
                                               @RequestParam int year,
                                               @RequestParam int month,
                                               @RequestParam(required = false) Long beforeId) {
        return revenue.donations(member.id(), HistoryPeriod.of(year, month, beforeId));
    }
}
