package com.livestream.chat;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

class ChatBannedWordServiceTest {

    @Nested
    @DisplayName("ChatBannedWordService.comparable")
    class Comparable {

        // \u1106\u1161\u11AF는 자모로 나뉜 "말"이다
        @Test
        @DisplayName("should give the same text when only spaces case or jamo composition differ")
        void ignoresSpacesCaseAndDecomposition() {
            assertThat(List.of("Bad 말", " b a d\u3000말 ", "BAD\u00A0\u1106\u1161\u11AF", "bad\u1106 \u1161\t\u11AF"))
                    .allSatisfy(text -> assertThat(ChatBannedWordService.comparable(text)).isEqualTo("bad\uB9D0"));
        }
    }
}
