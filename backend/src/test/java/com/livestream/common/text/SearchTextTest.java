package com.livestream.common.text;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.livestream.common.error.BusinessException;
import com.livestream.common.error.ErrorCode;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;

class SearchTextTest {

    @Nested
    @DisplayName("requireQuery")
    class RequireQuery {

        @Test
        @DisplayName("should remove only edge whitespace, including the full-width space and the byte order mark")
        void trimsEdges() {
            assertThat(SearchText.requireQuery("\uFEFF\u3000 a  b \u3000\n")).isEqualTo("a  b");
        }

        @Test
        @DisplayName("should accept 30 characters after trimming")
        void acceptsMaximumLength() {
            String query = "x".repeat(30);

            assertThat(SearchText.requireQuery(" " + query + " ")).isEqualTo(query);
        }

        @ParameterizedTest
        @NullSource
        @ValueSource(strings = {"", " \u3000 ", "1234567890123456789012345678901"})
        @DisplayName("should throw INVALID_INPUT when the query is missing, blank or 31 characters")
        void rejectsInvalidQuery(String query) {
            assertThatThrownBy(() -> SearchText.requireQuery(query))
                    .isInstanceOf(BusinessException.class)
                    .extracting("code").isEqualTo(ErrorCode.INVALID_INPUT);
        }
    }
}
