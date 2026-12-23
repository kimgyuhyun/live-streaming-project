package com.livestream.chat;

import com.livestream.common.error.BusinessException;
import com.livestream.common.error.ErrorCode;

// 막힌 회원의 후원. 풀리는 때가 든 문구를 싣는다
public class ChannelRestrictedException extends BusinessException {

    ChannelRestrictedException(String message) {
        super(ErrorCode.CHANNEL_RESTRICTED, message);
    }
}
