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

    private final DonationAlertSettingsService service;

    DonationAlertSettingsController(DonationAlertSettingsService service) {
        this.service = service;
    }

    @GetMapping("/api/channels/{channelId}/alert-settings")
    DonationAlertSettings get(@PathVariable long channelId) {
        return service.get(channelId);
    }

    @PutMapping("/api/studio/alert-settings")
    DonationAlertSettings put(@AuthenticationPrincipal LoginMember member, @RequestBody JsonNode body) {
        DonationAlertSettings settings = new DonationAlertSettings(
                booleanValue(body.path("soundEnabled")), integerValue(body.path("soundVolume")),
                booleanValue(body.path("ttsEnabled")), integerValue(body.path("ttsVolume")),
                rateValue(body.path("ttsRate").textValue()));
        return service.save(member.id(), settings);
    }

    private static Boolean booleanValue(JsonNode value) {
        return value.isBoolean() ? value.booleanValue() : null;
    }

    private static Integer integerValue(JsonNode value) {
        return value.isIntegralNumber() && value.canConvertToInt() ? value.intValue() : null;
    }

    private static DonationAlertSettings.TtsRate rateValue(String value) {
        return switch (value) {
            case "NORMAL" -> DonationAlertSettings.TtsRate.NORMAL;
            case "FAST" -> DonationAlertSettings.TtsRate.FAST;
            case "FASTER" -> DonationAlertSettings.TtsRate.FASTER;
            case null, default -> null;
        };
    }
}
