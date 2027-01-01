package com.livestream.common.text;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;

import java.time.Duration;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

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
}
