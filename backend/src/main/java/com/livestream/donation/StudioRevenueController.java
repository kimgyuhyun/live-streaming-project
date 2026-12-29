package com.livestream.donation;

import com.fasterxml.jackson.databind.node.NullNode;
import com.livestream.member.LoginMember;
import org.springframework.http.MediaType;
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

    @GetMapping(value = "/broadcast/donation-summary", produces = MediaType.APPLICATION_JSON_VALUE)
    Object donationSummary(@AuthenticationPrincipal LoginMember member) {
        DonationSummary summary = revenue.donationSummary(member.id());
        return summary == null ? NullNode.getInstance() : summary;
    }

    @GetMapping("/donations")
    HistoryPage<ReceivedDonationItem> donations(@AuthenticationPrincipal LoginMember member,
                                               @RequestParam int year,
                                               @RequestParam int month,
                                               @RequestParam(required = false) Long beforeId) {
        return revenue.donations(member.id(), HistoryPeriod.of(year, month, beforeId));
    }

    @GetMapping("/donations/monthly")
    HistoryPage<MonthlyDonationItem> monthlyDonations(@AuthenticationPrincipal LoginMember member,
                                                      @RequestParam int year) {
        return revenue.monthlyDonations(member.id(), HistoryPeriod.ofYear(year));
    }
}
