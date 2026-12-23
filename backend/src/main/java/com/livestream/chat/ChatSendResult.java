package com.livestream.chat;

// 보내기 결과. message는 거부됐을 때 보낸 사람에게만 보이는 문구다
record ChatSendResult(Code code, String message) {

    enum Code {
        SENT, LOGIN_REQUIRED, BROADCAST_ENDED, RESTRICTED, RATE_LIMITED, CHECK_FAILED
    }

    static final ChatSendResult SENT = new ChatSendResult(Code.SENT, null);
    static final ChatSendResult LOGIN_REQUIRED = new ChatSendResult(Code.LOGIN_REQUIRED, "로그인이 필요합니다");
    static final ChatSendResult BROADCAST_ENDED = new ChatSendResult(Code.BROADCAST_ENDED, "방송이 종료되었습니다");
    static final ChatSendResult RATE_LIMITED = new ChatSendResult(Code.RATE_LIMITED, "잠시 후 다시 보내 주세요");
    // Redis나 DB에서 확인하지 못했다. 확인하지 못한 채로 내보내지 않는다
    static final ChatSendResult CHECK_FAILED = new ChatSendResult(Code.CHECK_FAILED, "잠시 후 다시 시도해 주세요");

    static ChatSendResult restricted(ActiveRestriction restriction) {
        return new ChatSendResult(Code.RESTRICTED, restriction.message());
    }

    @Override
    public String toString() {
        return code.name();
    }
}
