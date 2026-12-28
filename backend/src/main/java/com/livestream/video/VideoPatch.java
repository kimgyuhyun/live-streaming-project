package com.livestream.video;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.databind.JsonNode;
import com.livestream.common.error.BusinessException;
import com.livestream.common.error.ErrorCode;
import java.util.ArrayList;
import java.util.List;

record VideoPatch(String title, Long categoryId, List<String> tags, Boolean isPublic, boolean categoryProvided) {
    @JsonCreator(mode = JsonCreator.Mode.DELEGATING)
    static VideoPatch parse(JsonNode body) {
        if (!body.isObject()) throw invalid();
        var title = body.get("title");
        var category = body.get("categoryId");
        var visibility = body.get("isPublic");
        var tags = body.get("tags");
        if (title != null && !title.isTextual()
                || category != null && !category.isNull() && !(category.isIntegralNumber() && category.canConvertToLong())
                || visibility != null && !visibility.isBoolean()
                || tags != null && !tags.isArray()) throw invalid();
        List<String> names = null;
        if (tags != null) {
            names = new ArrayList<>();
            for (JsonNode tag : tags) {
                if (!tag.isTextual()) throw invalid();
                names.add(tag.textValue());
            }
        }
        return new VideoPatch(title == null ? null : title.textValue().strip(),
                category == null || category.isNull() ? null : category.longValue(), names,
                visibility == null ? null : visibility.booleanValue(), category != null);
    }

    private static BusinessException invalid() {
        return new BusinessException(ErrorCode.INVALID_INPUT);
    }
}
