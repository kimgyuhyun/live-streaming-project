package com.livestream.channel;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.databind.JsonNode;

public record UpdateCategoryRequest(Long categoryId) {

    @JsonCreator(mode = JsonCreator.Mode.DELEGATING)
    public static UpdateCategoryRequest fromJson(JsonNode body) {
        JsonNode categoryId = body.path("categoryId");
        if (categoryId.isNull()) {
            return new UpdateCategoryRequest(null);
        }
        if (categoryId.isIntegralNumber() && categoryId.canConvertToLong()) {
            return new UpdateCategoryRequest(categoryId.longValue());
        }
        throw new IllegalArgumentException("categoryId must be an integer or null");
    }
}
