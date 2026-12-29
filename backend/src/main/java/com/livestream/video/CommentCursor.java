package com.livestream.video;

import com.livestream.common.error.BusinessException;
import com.livestream.common.error.ErrorCode;
import java.nio.ByteBuffer;
import java.time.DateTimeException;
import java.time.Instant;
import java.util.Base64;

record CommentCursor(Instant createdAt, long id) {
    private static final int SIZE = Long.BYTES * 4 + Integer.BYTES;

    String encode(long videoId, Long parentId) {
        var data = ByteBuffer.allocate(SIZE).putLong(videoId).putLong(parentId == null ? 0 : parentId)
                .putLong(createdAt.getEpochSecond()).putInt(createdAt.getNano()).putLong(id);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(data.array());
    }

    static CommentCursor parse(long videoId, CommentQuery query) {
        if (query.cursor() == null) return null;
        if (query.cursor().length() != SIZE / 3 * 4) throw new BusinessException(ErrorCode.INVALID_INPUT);
        try {
            var data = ByteBuffer.wrap(Base64.getUrlDecoder().decode(query.cursor()));
            if (data.remaining() != SIZE || data.getLong() != videoId
                    || data.getLong() != (query.parentId() == null ? 0 : query.parentId())) {
                throw new BusinessException(ErrorCode.INVALID_INPUT);
            }
            long seconds = data.getLong();
            int nanos = data.getInt();
            long id = data.getLong();
            if (id <= 0 || nanos < 0 || nanos >= 1_000_000_000 || seconds < 0 || seconds > 253402300799L) {
                throw new BusinessException(ErrorCode.INVALID_INPUT);
            }
            return new CommentCursor(Instant.ofEpochSecond(seconds, nanos), id);
        } catch (IllegalArgumentException | DateTimeException e) {
            throw new BusinessException(ErrorCode.INVALID_INPUT);
        }
    }
}
