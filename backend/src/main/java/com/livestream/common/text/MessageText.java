package com.livestream.common.text;

// 채팅·후원 메시지 정리 규칙(사양 6절·8절). 제어 문자는 공백으로, 앞뒤 공백은 빼고, 글자 수는 보이는 글자로 센다
public final class MessageText {

    private MessageText() {
    }

    public static String normalize(String text) {
        throw new UnsupportedOperationException("not implemented");
    }

    public static int visibleLength(String text) {
        throw new UnsupportedOperationException("not implemented");
    }
}
