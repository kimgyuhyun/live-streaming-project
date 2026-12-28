package com.livestream.channel;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.databind.JsonNode;
import jakarta.validation.constraints.NotNull;

record ReplaySettingRequest(@NotNull ReplaySetting setting) {
    @JsonCreator(mode = JsonCreator.Mode.DELEGATING)
    public static ReplaySettingRequest fromJson(JsonNode body) {
        JsonNode setting = body.path("setting");
        if (!setting.isTextual()) throw new IllegalArgumentException("setting must be a string");
        return new ReplaySettingRequest(ReplaySetting.valueOf(setting.textValue()));
    }
}
