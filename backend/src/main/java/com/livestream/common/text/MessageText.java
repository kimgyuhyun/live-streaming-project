package com.livestream.common.text;

import java.text.BreakIterator;
import java.util.Locale;

// 채팅·후원 메시지 정리 규칙(사양 6절·8절). 제어 문자는 공백으로, 앞뒤 공백은 빼고, 글자 수는 보이는 글자로 센다.
// 채팅(#63)이 처음 만들었고 후원(#73)이 같이 쓴다
public final class MessageText {

    private MessageText() {
    }

    public static String normalize(String text) {
        return text.replaceAll("\\p{Cc}", " ").trim();
    }

    public static int visibleLength(String text) {
        BreakIterator iterator = BreakIterator.getCharacterInstance(Locale.ROOT);
        iterator.setText(text);
        int length = 0;
        iterator.first();
        while (iterator.next() != BreakIterator.DONE) {
            length++;
        }
        return length;
    }
}
