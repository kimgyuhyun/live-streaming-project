package com.livestream.chat;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.OffsetDateTime;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

class ActiveRestrictionTest {

    @Nested
    @DisplayName("ActiveRestriction.message")
    class MessageText {

        @Test
        @DisplayName("should name the end in Korean time as 12월 24일 18:40 when the restriction ends at 09:40 UTC")
        void namesEndInKoreanTime() {
            assertThat(until("2026-12-24T09:40:00Z").message())
                    .isEqualTo("12월 24일 18:40까지 이 채널에서 활동이 제한되었습니다");
        }

        @Test
        @DisplayName("should roll over to 1월 1일 00:05 when the end is 15:05 UTC on December 31")
        void rollsOverToNextDay() {
            assertThat(until("2026-12-31T15:05:00Z").message())
                    .isEqualTo("1월 1일 00:05까지 이 채널에서 활동이 제한되었습니다");
        }

        @Test
        @DisplayName("should omit the end time when the restriction is permanent")
        void omitsEndWhenPermanent() {
            assertThat(new ActiveRestriction(1, null).message()).isEqualTo("이 채널에서 활동이 제한되었습니다");
        }
    }

    private static ActiveRestriction until(String expiresAt) {
        return new ActiveRestriction(1, OffsetDateTime.parse(expiresAt));
    }
}
