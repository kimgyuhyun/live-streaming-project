package com.livestream.video;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.databind.JsonNode;
import com.livestream.common.error.BusinessException;
import com.livestream.common.error.ErrorCode;
import java.util.List;

record UploadRequest(String title, Long categoryId, List<String> tags, long sizeBytes, boolean replacePrevious) {
    @JsonCreator(mode = JsonCreator.Mode.DELEGATING)
    static UploadRequest parse(JsonNode body) {
        var metadata = VideoPatch.parse(body);
        var bytes = body.path("sizeBytes");
        var replace = body.path("replacePrevious");
        if (!bytes.isIntegralNumber() || !bytes.canConvertToLong()
                || !replace.isMissingNode() && !replace.isBoolean()) {
            throw new BusinessException(ErrorCode.INVALID_INPUT);
        }
        return new UploadRequest(metadata.title(), metadata.categoryId(), metadata.tags(),
                bytes.longValue(), replace.booleanValue());
    }
}
