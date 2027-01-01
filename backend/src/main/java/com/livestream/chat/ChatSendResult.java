package com.livestream.chat;

import com.livestream.common.error.ErrorCode;

// 보내기 결과. message는 거부됐을 때 보낸 사람에게만 보이는 문구다
record ChatSendResult(Code code, String message, Integer remainingSeconds) {

    private ChatSendResult(Code code, String message) {
        this(code, message, null);
    }

    enum Code {
        SENT, LOGIN_REQUIRED, BROADCAST_ENDED, RESTRICTED, FOLLOWERS_ONLY, BANNED_WORD, RATE_LIMITED, SLOW_MODE, CHECK_FAILED;

        // 잠시 뒤 그대로 다시 보낼 수 있는 거절이면 true. 쓴 글을 보낸 사람에게 돌려준다
        boolean returnsText() {
            return switch (this) {
                case RATE_LIMITED, SLOW_MODE -> true;
                case SENT, LOGIN_REQUIRED, BROADCAST_ENDED, RESTRICTED, FOLLOWERS_ONLY, BANNED_WORD, CHECK_FAILED -> false;
            };
        }
    }

    static final ChatSendResult SENT = new ChatSendResult(Code.SENT, null);
    static final ChatSendResult LOGIN_REQUIRED = new ChatSendResult(Code.LOGIN_REQUIRED, "로그인이 필요합니다");
    static final ChatSendResult BROADCAST_ENDED = new ChatSendResult(Code.BROADCAST_ENDED, "방송이 종료되었습니다");
    static final ChatSendResult RATE_LIMITED = new ChatSendResult(Code.RATE_LIMITED, "잠시 후 다시 보내 주세요");
    static final ChatSendResult FOLLOWERS_ONLY = new ChatSendResult(Code.FOLLOWERS_ONLY, "팔로워만 채팅할 수 있습니다");
    // 어떤 단어인지는 알려 주지 않는다
    static final ChatSendResult BANNED_WORD = new ChatSendResult(Code.BANNED_WORD, ErrorCode.BANNED_WORD.getMessage());
    // Redis나 DB에서 확인하지 못했다. 확인하지 못한 채로 내보내지 않는다
    static final ChatSendResult CHECK_FAILED = new ChatSendResult(Code.CHECK_FAILED, "잠시 후 다시 시도해 주세요");

    static ChatSendResult restricted(ActiveRestriction restriction) {
        return new ChatSendResult(Code.RESTRICTED, restriction.message());
    }

    static ChatSendResult slowMode(int remainingSeconds) {
        return new ChatSendResult(Code.SLOW_MODE, remainingSeconds + "초 후에 보낼 수 있습니다", remainingSeconds);
    }

    @Override
    public String toString() {
        return code.name();
    }
}
