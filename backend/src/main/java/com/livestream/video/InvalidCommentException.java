package com.livestream.video;

import com.livestream.common.error.BusinessException;
import com.livestream.common.error.ErrorCode;

public class InvalidCommentException extends BusinessException {
    public InvalidCommentException(String message) {
        super(ErrorCode.INVALID_INPUT, message);
    }
}
