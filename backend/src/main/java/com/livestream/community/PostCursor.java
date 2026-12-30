package com.livestream.community;

import com.livestream.common.error.BusinessException;
import com.livestream.common.error.ErrorCode;
import java.time.Instant;

record PostCursor(Instant createdAt, long id) {
    String encode(long channelId) {
        return "post/" + channelId + "/" + createdAt + "/" + id;
    }

    static PostCursor parse(long channelId, String value) {
        if (value == null) return null;
        String[] parts = value.split("/", -1);
        if (parts.length != 4) throw new BusinessException(ErrorCode.INVALID_INPUT);
        try {
            var cursor = new PostCursor(Instant.parse(parts[2]), Long.parseLong(parts[3]));
            if (cursor.id() <= 0 || !cursor.encode(channelId).equals(value)
                    || cursor.createdAt().isBefore(Instant.EPOCH)
                    || cursor.createdAt().isAfter(Instant.parse("9999-12-31T23:59:59.999999Z"))) {
                throw new BusinessException(ErrorCode.INVALID_INPUT);
            }
            return cursor;
        } catch (NumberFormatException | java.time.format.DateTimeParseException invalid) {
            throw new BusinessException(ErrorCode.INVALID_INPUT);
        }
    }
}
