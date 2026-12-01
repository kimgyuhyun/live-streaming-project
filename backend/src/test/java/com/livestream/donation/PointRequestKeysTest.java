package com.livestream.donation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.livestream.common.error.BusinessException;
import com.livestream.common.error.ErrorCode;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

class PointRequestKeysTest {

    private static final String UUID = "3f2b8c1e-9a4d-4e7b-b6c5-0d1e2f3a4b5c";

    @Nested
    @DisplayName("PointRequestKeys.require")
    class Require {

        @Test
        @DisplayName("should return the key in lower case when the header is an upper-case UUID")
        void lowerCases() {
            assertThat(PointRequestKeys.require(UUID.toUpperCase())).isEqualTo(UUID);
        }

        @Test
        @DisplayName("should throw POINT_REQUEST_KEY_REQUIRED when the header is empty")
        void rejectsEmpty() {
            assertThatThrownBy(() -> PointRequestKeys.require(""))
                    .isInstanceOf(BusinessException.class)
                    .extracting("code").isEqualTo(ErrorCode.POINT_REQUEST_KEY_REQUIRED);
        }

        @Test
        @DisplayName("should throw POINT_REQUEST_KEY_REQUIRED when a valid UUID has one extra character")
        void rejectsExtraCharacter() {
            assertThatThrownBy(() -> PointRequestKeys.require(UUID + "a"))
                    .isInstanceOf(BusinessException.class)
                    .extracting("code").isEqualTo(ErrorCode.POINT_REQUEST_KEY_REQUIRED);
        }

        @Test
        @DisplayName("should throw POINT_REQUEST_KEY_REQUIRED when the header is missing")
        void rejectsMissing() {
            assertThatThrownBy(() -> PointRequestKeys.require(null))
                    .isInstanceOf(BusinessException.class)
                    .extracting("code").isEqualTo(ErrorCode.POINT_REQUEST_KEY_REQUIRED);
        }

        // java.util.UUID.fromString은 "1-1-1-1-1"도 받는다. 자리 수까지 본다
        @Test
        @DisplayName("should throw POINT_REQUEST_KEY_REQUIRED when the header is not in the 8-4-4-4-12 hex form")
        void rejectsShortForm() {
            assertThatThrownBy(() -> PointRequestKeys.require("1-1-1-1-1"))
                    .isInstanceOf(BusinessException.class)
                    .extracting("code").isEqualTo(ErrorCode.POINT_REQUEST_KEY_REQUIRED);
        }
    }
}
