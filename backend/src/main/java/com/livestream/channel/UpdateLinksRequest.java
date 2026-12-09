package com.livestream.channel;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.databind.JsonNode;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.util.ArrayList;
import java.util.List;

public record UpdateLinksRequest(
        @NotNull(message = "링크 목록을 보내 주세요")
        @Size(max = 5, message = "링크는 5개까지 넣을 수 있습니다")
        List<@NotNull(message = INVALID_LINK)
             @Size(max = 300, message = INVALID_LINK)
             @Pattern(regexp = "https?://(?=[^/?#])[!-~]+", message = INVALID_LINK) String> links) {

    private static final String INVALID_LINK = "링크는 http:// 또는 https://로 시작하는 300자 이하 주소만 넣을 수 있습니다";

    @JsonCreator(mode = JsonCreator.Mode.DELEGATING)
    public static UpdateLinksRequest fromJson(JsonNode body) {
        JsonNode links = body.path("links");
        if (links.isMissingNode() || links.isNull()) {
            return new UpdateLinksRequest(null);
        }
        if (!links.isArray()) {
            throw new IllegalArgumentException("links must be an array");
        }
        List<String> values = new ArrayList<>(links.size());
        for (JsonNode link : links) {
            if (!link.isNull() && !link.isTextual()) {
                throw new IllegalArgumentException("links must contain strings");
            }
            values.add(link.textValue());
        }
        return new UpdateLinksRequest(values);
    }
}
