package com.livestream.broadcast;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

class WatchNumbersTest {

    private static final String VIEWER = "AbCdEfGhIjKlMnOpQrS-_0";
    private static final String PLAY = "0123456789012345678901";

    @Nested
    @DisplayName("from")
    class From {

        @Test
        @DisplayName("should return both numbers when v and p each appear once in any order among other parameters")
        void readsByName() {
            assertThat(WatchNumbers.from("v=" + VIEWER + "&p=" + PLAY)).contains(new WatchNumbers(VIEWER, PLAY));
            assertThat(WatchNumbers.from("cookieCheck=1&p=" + PLAY + "&v=" + VIEWER))
                    .contains(new WatchNumbers(VIEWER, PLAY));
        }

        @Test
        @DisplayName("should return numbers only at 22 characters when v or p has 21 22 or 23")
        void acceptsOnlyTwentyTwoCharacters() {
            assertThat(WatchNumbers.from("v=" + VIEWER + "&p=" + PLAY)).isPresent();
            assertThat(WatchNumbers.from("v=" + VIEWER.substring(1) + "&p=" + PLAY)).isEmpty();
            assertThat(WatchNumbers.from("v=" + VIEWER + "a&p=" + PLAY)).isEmpty();
            assertThat(WatchNumbers.from("v=" + VIEWER + "&p=" + PLAY.substring(1))).isEmpty();
            assertThat(WatchNumbers.from("v=" + VIEWER + "&p=" + PLAY + "2")).isEmpty();
        }

        @Test
        @DisplayName("should return empty when the query is missing or v or p is absent repeated or has a character outside the URL-safe set")
        void rejectsOtherShapes() {
            String valid = "v=" + VIEWER + "&p=" + PLAY;
            assertThat(WatchNumbers.from(null)).isEmpty();
            assertThat(WatchNumbers.from("")).isEmpty();
            assertThat(WatchNumbers.from("v=" + VIEWER)).isEmpty();
            assertThat(WatchNumbers.from("p=" + PLAY)).isEmpty();
            assertThat(WatchNumbers.from(valid + "&v=" + VIEWER)).isEmpty();
            assertThat(WatchNumbers.from(valid + "&p=")).isEmpty();
            assertThat(WatchNumbers.from("v=" + VIEWER.replace('_', '+') + "&p=" + PLAY)).isEmpty();
            assertThat(WatchNumbers.from("v=" + VIEWER + "&p=" + PLAY.replace("9", "%"))).isEmpty();
            assertThat(WatchNumbers.from("v=" + VIEWER + "\n&p=" + PLAY)).isEmpty();
        }
    }
}
