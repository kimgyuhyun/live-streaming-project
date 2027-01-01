package com.livestream.common.text;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;

import java.time.Duration;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class MessageTextTest {

    @Nested
    @DisplayName("normalize")
    class Normalize {

        @Test
        @DisplayName("should return an empty text when the message has only full-width and no-break spaces")
        void emptiesUnicodeBlanks() {
            assertThat(MessageText.normalize("\u3000\u00A0")).isEmpty();
        }

        @Test
        @DisplayName("should remove only edge whitespace when full-width spaces and control characters are mixed")
        void trimsEdges() {
            assertThat(MessageText.normalize("\n\u3000 안\u3000\n녕 \u00A0\t")).isEqualTo("안\u3000 녕");
        }

        @Test
        @DisplayName("should finish quickly when a million spaces are inside the message")
        void handlesLongInnerWhitespace() {
            String text = "a" + "\u3000".repeat(1_000_000) + "b";

            assertThat(assertTimeoutPreemptively(Duration.ofSeconds(5), () -> MessageText.normalize(text)))
                    .isEqualTo(text);
        }
    }

    @Nested
    @DisplayName("hasVisibleText")
    class HasVisibleText {

        @ParameterizedTest(name = "[{index}]")
        @ValueSource(strings = {
                "", " ", "\n", "\u0000", "\u0085", "\u00A0", "\u3000", "\u2028",
                "\u00AD", "\u061C", "\u180E", "\u200B", "\u200D", "\u200E", "\u202E", "\u2060", "\uFEFF",
                "\uDB40\uDC67", "\uD834\uDD73",
                "\u115F", "\u1160", "\u3164", "\uFFA0", "\u2800",
                "\uFE00", "\uFE0F", "\uDB40\uDD00", "\uDB40\uDDEF",
                "\u034F", "\u17B4", "\u17B5", "\u180B", "\u180F", "\uD834\uDD59",
                "\u200B\u3164 \n\uFE0F\u2800\u200D\uDB40\uDD00"
        })
        @DisplayName("should return false when every character is invisible")
        void rejectsInvisible(String text) {
            assertThat(MessageText.hasVisibleText(text)).isFalse();
        }

        @ParameterizedTest(name = "[{index}]")
        @ValueSource(strings = {
                "👨\u200D👩\u200D👧\u200D👦", "❤\uFE0F", "1\uFE0F\u20E3",
                "🏴\uDB40\uDC67\uDB40\uDC62\uDB40\uDC65\uDB40\uDC6E\uDB40\uDC67\uDB40\uDC7F",
                "🇰🇷", "\u1112\u119E\u11AB", "\u115F\u1161",
                ".", "مرحبا", "สวัสดี", "\u200B\u3164가\u200B"
        })
        @DisplayName("should return true when at least one character is visible")
        void acceptsVisible(String text) {
            assertThat(MessageText.hasVisibleText(text)).isTrue();
        }

        @Test
        @DisplayName("should finish quickly when a million invisible characters precede one visible character")
        void handlesLongInvisibleText() {
            String text = "\u200B".repeat(1_000_000) + "가";

            assertThat(assertTimeoutPreemptively(Duration.ofSeconds(5), () -> MessageText.hasVisibleText(text))).isTrue();
        }
    }
}
