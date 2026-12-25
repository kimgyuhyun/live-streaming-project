package com.livestream.channel;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.livestream.common.error.BusinessException;
import com.livestream.common.error.ErrorCode;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

class ChannelImageKindTest {

    @Nested
    @DisplayName("ChannelImageKind.of")
    class Of {

        @Test
        @DisplayName("should return the kind when the path value is profile or banner")
        void returnsKind() {
            assertThat(ChannelImageKind.of("profile")).isEqualTo(ChannelImageKind.PROFILE);
            assertThat(ChannelImageKind.of("banner")).isEqualTo(ChannelImageKind.BANNER);
        }

        @Test
        @DisplayName("should return PREVIEW when the path value is preview")
        void returnsPreview() {
            assertThat(ChannelImageKind.of("preview")).isEqualTo(ChannelImageKind.PREVIEW);
        }

        @Test
        @DisplayName("should reject with INVALID_INPUT when the path value is none of profile, preview and banner")
        void rejectsOthers() {
            for (String value : List.of("thumbnail", "PROFILE", "")) {
                assertThatThrownBy(() -> ChannelImageKind.of(value)).as(value)
                        .isInstanceOfSatisfying(BusinessException.class,
                                e -> assertThat(e.getCode()).isEqualTo(ErrorCode.INVALID_INPUT));
            }
        }
    }

    @Nested
    @DisplayName("ChannelImageKind.accepts")
    class Accepts {

        @Test
        @DisplayName("should accept 80x80 and 320x320 but reject 79x79 and 321x321 when the kind is profile")
        void profileSize() {
            assertThat(ChannelImageKind.PROFILE.accepts(80, 80)).isTrue();
            assertThat(ChannelImageKind.PROFILE.accepts(320, 320)).isTrue();
            assertThat(ChannelImageKind.PROFILE.accepts(79, 79)).isFalse();
            assertThat(ChannelImageKind.PROFILE.accepts(321, 321)).isFalse();
        }

        @Test
        @DisplayName("should accept 300x75 and 1200x300 but reject 299x75, 300x74, 1201x300 and 1200x301 when the kind is banner")
        void bannerSize() {
            assertThat(ChannelImageKind.BANNER.accepts(300, 75)).isTrue();
            assertThat(ChannelImageKind.BANNER.accepts(1200, 300)).isTrue();
            assertThat(ChannelImageKind.BANNER.accepts(299, 75)).isFalse();
            assertThat(ChannelImageKind.BANNER.accepts(300, 74)).isFalse();
            assertThat(ChannelImageKind.BANNER.accepts(1201, 300)).isFalse();
            assertThat(ChannelImageKind.BANNER.accepts(1200, 301)).isFalse();
        }

        @Test
        @DisplayName("should accept 320x180 and 1280x720 but reject 319x180, 320x179, 1281x720 and 1280x721 when the kind is preview")
        void previewSize() {
            assertThat(ChannelImageKind.PREVIEW.accepts(320, 180)).isTrue();
            assertThat(ChannelImageKind.PREVIEW.accepts(1280, 720)).isTrue();
            assertThat(ChannelImageKind.PREVIEW.accepts(319, 180)).isFalse();
            assertThat(ChannelImageKind.PREVIEW.accepts(320, 179)).isFalse();
            assertThat(ChannelImageKind.PREVIEW.accepts(1281, 720)).isFalse();
            assertThat(ChannelImageKind.PREVIEW.accepts(1280, 721)).isFalse();
        }

        // 배너 1000×250이 정확한 비율이다. 1002×250은 250.5라 세로 249.5~251.5 안의 정수만 맞는다
        @Test
        @DisplayName("should accept a height one pixel off the ratio but reject two pixels off")
        void ratio() {
            assertThat(ChannelImageKind.PROFILE.accepts(320, 319)).isTrue();
            assertThat(ChannelImageKind.PROFILE.accepts(319, 320)).isTrue();
            assertThat(ChannelImageKind.PROFILE.accepts(320, 318)).isFalse();
            assertThat(ChannelImageKind.PROFILE.accepts(318, 320)).isFalse();
            assertThat(ChannelImageKind.BANNER.accepts(1000, 251)).isTrue();
            assertThat(ChannelImageKind.BANNER.accepts(1000, 252)).isFalse();
            assertThat(ChannelImageKind.BANNER.accepts(1002, 250)).isTrue();
            assertThat(ChannelImageKind.BANNER.accepts(1002, 249)).isFalse();
        }
    }
}
