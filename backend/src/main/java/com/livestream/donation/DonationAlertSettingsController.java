package com.livestream.donation;

import com.fasterxml.jackson.databind.JsonNode;
import com.livestream.member.LoginMember;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

@RestController
class DonationAlertSettingsController {

    @GetMapping("/api/channels/{channelId}/alert-settings")
    DonationAlertSettings get(@PathVariable long channelId) {
        throw new UnsupportedOperationException("not implemented");
    }

    @PutMapping("/api/studio/alert-settings")
    DonationAlertSettings put(@AuthenticationPrincipal LoginMember member, @RequestBody JsonNode body) {
        throw new UnsupportedOperationException("not implemented");
    }
}
