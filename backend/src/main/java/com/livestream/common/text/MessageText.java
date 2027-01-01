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
    // 화면의 hasVisibleText(donationRules.ts)와 같은 목록이다. 공백·제어·서식 문자에 들지 않지만 화면에 보이지 않는 것을 더한다:
    // 글자 결합 방지(34F), 크메르어 내재 모음(17B4·17B5), 모양 지정자(180B~180F·FE00~FE0F·E0100~E01EF),
    // 한글 채움(115F·1160·3164·FFA0), 빈 점자(2800), 빈 음표 머리(1D159)
    private static final Pattern VISIBLE = Pattern.compile("[^\\s\\p{Z}\\p{Cc}\\p{Cf}"
            + "\\x{34F}\\x{17B4}\\x{17B5}\\x{180B}-\\x{180F}\\x{FE00}-\\x{FE0F}\\x{E0100}-\\x{E01EF}"
            + "\\x{115F}\\x{1160}\\x{3164}\\x{FFA0}\\x{2800}\\x{1D159}]");

    private MessageText() {
    }

    public static String normalize(String text) {
        return EDGE_WHITESPACE.matcher(text.replaceAll("\\p{Cc}", " ")).replaceAll("");
    }

    // 보이지 않는 글자를 지우면 이모지가 깨지므로(U+200D) 본문은 그대로 두고 빈 글인지만 답한다
    public static boolean hasVisibleText(String text) {
        return VISIBLE.matcher(text).find();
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
