package com.livestream.chat;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.databind.JsonNode;
import com.livestream.common.error.BusinessException;
import com.livestream.common.error.ErrorCode;
import com.livestream.member.LoginMember;
import com.livestream.member.Role;
import java.util.Set;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/studio/chat-settings")
class StudioChatSettingsController {

    private final ChatSettingsService settings;

    StudioChatSettingsController(ChatSettingsService settings) {
        this.settings = settings;
    }

    @GetMapping
    ChatSettings get(@AuthenticationPrincipal LoginMember member) {
        return settings.get(streamerId(member));
    }

    @PutMapping("/audience")
    ChatSettings updateAudience(@AuthenticationPrincipal LoginMember member, @RequestBody UpdateAudienceRequest request) {
        return settings.updateAudience(streamerId(member), request.audience());
    }

    @PutMapping("/slow-mode")
    ChatSettings updateSlowMode(@AuthenticationPrincipal LoginMember member, @RequestBody UpdateSlowModeRequest request) {
        return settings.updateSlowMode(streamerId(member), request.slowModeEnabled(), request.slowModeSeconds());
    }

    private static long streamerId(LoginMember member) {
        if (member.role() != Role.STREAMER) {
            throw new BusinessException(ErrorCode.FORBIDDEN);
        }
        return member.id();
    }

    // Jackson이 숫자를 enum 순번으로, 문자열과 소수를 boolean·정수로 바꾸기 전에 원래 타입을 검사한다.
    record UpdateAudienceRequest(Audience audience) {
        @JsonCreator(mode = JsonCreator.Mode.DELEGATING)
        static UpdateAudienceRequest fromJson(JsonNode body) {
            return new UpdateAudienceRequest(Audience.valueOf(body.path("audience").asText()));
        }
    }

    record UpdateSlowModeRequest(Boolean slowModeEnabled, Integer slowModeSeconds) {
        @JsonCreator(mode = JsonCreator.Mode.DELEGATING)
        static UpdateSlowModeRequest fromJson(JsonNode body) {
            JsonNode enabled = body.path("slowModeEnabled");
            JsonNode seconds = body.path("slowModeSeconds");
            if (!enabled.isBoolean() || !seconds.isIntegralNumber() || !seconds.canConvertToInt()
                    || !Set.of(3, 5, 10, 30, 60).contains(seconds.intValue())) {
                throw new IllegalArgumentException("Invalid slow mode");
            }
            return new UpdateSlowModeRequest(enabled.booleanValue(), seconds.intValue());
        }
    }
}
