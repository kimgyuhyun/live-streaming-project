package com.livestream.channel;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.databind.JsonNode;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.util.ArrayList;
import java.util.List;

public record UpdateTagsRequest(
        @NotNull(message = "태그 목록을 보내 주세요")
        @Size(max = 5, message = "태그는 5개까지 넣을 수 있습니다")
        List<@NotNull(message = INVALID_TAG)
             @Pattern(regexp = ChannelTagRules.NAME_PATTERN, message = INVALID_TAG) String> tags) {

    private static final String INVALID_TAG = "태그는 공백·특수문자 없이 15자까지 입력할 수 있습니다";

    @JsonCreator(mode = JsonCreator.Mode.DELEGATING)
    public static UpdateTagsRequest fromJson(JsonNode body) {
        JsonNode tags = body.path("tags");
        if (tags.isMissingNode() || tags.isNull()) {
            return new UpdateTagsRequest(null);
        }
        if (!tags.isArray()) {
            throw new IllegalArgumentException("tags must be an array");
        }
        List<String> values = new ArrayList<>(tags.size());
        for (JsonNode tag : tags) {
            if (!tag.isNull() && !tag.isTextual()) {
                throw new IllegalArgumentException("tags must contain strings");
            }
            values.add(tag.textValue());
        }
        return new UpdateTagsRequest(values);
    }
}
