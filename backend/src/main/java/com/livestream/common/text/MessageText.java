package com.livestream.common.text;

import java.text.BreakIterator;
import java.util.Locale;
import java.util.regex.Pattern;

// 채팅·후원 메시지 정리 규칙(사양 6절·8절). 제어 문자는 공백으로, 앞뒤 공백은 빼고, 글자 수는 보이는 글자로 센다.
// 채팅(#63)이 처음 만들었고 후원(#73)이 같이 쓴다
public final class MessageText {

    private static final String WHITESPACE = "[\\s\\p{Z}]";
    // 뒤쪽 공백은 공백이 시작하는 자리에서만 찾는다. 자리마다 찾으면 안쪽 공백이 길 때 길이의 제곱으로 느려진다
    private static final Pattern EDGE_WHITESPACE =
            Pattern.compile("\\A" + WHITESPACE + "+|(?<!" + WHITESPACE + ")" + WHITESPACE + "+\\z");

    private MessageText() {
    }

    public static String normalize(String text) {
        return EDGE_WHITESPACE.matcher(text.replaceAll("\\p{Cc}", " ")).replaceAll("");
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
