package com.livestream.donation;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

class RequestFingerprintTest {

    private static final String CHARGE_PATH = "/api/me/points/charges";

    @Nested
    @DisplayName("RequestFingerprint.of")
    class Of {

        @Test
        @DisplayName("should return 64 hex characters that are equal for the same path and body")
        void sameInputSameFingerprint() {
            String first = RequestFingerprint.of(CHARGE_PATH, new ChargeRequest(1_000).canonical());
            String second = RequestFingerprint.of(CHARGE_PATH, new ChargeRequest(1_000).canonical());

            assertThat(first).matches("[0-9a-f]{64}").isEqualTo(second);
        }

        @Test
        @DisplayName("should return different fingerprints when the charge amounts differ")
        void differentAmount() {
            assertThat(RequestFingerprint.of(CHARGE_PATH, new ChargeRequest(1_000).canonical()))
                    .isNotEqualTo(RequestFingerprint.of(CHARGE_PATH, new ChargeRequest(2_000).canonical()));
        }

        @Test
        @DisplayName("should return different fingerprints when the same donation body goes to different channel paths")
        void differentPath() {
            String body = new DonationRequest(300, "화이팅").canonical();

            assertThat(RequestFingerprint.of("/api/channels/10/donations", body))
                    .isNotEqualTo(RequestFingerprint.of("/api/channels/11/donations", body));
        }

        @Test
        @DisplayName("should return the same fingerprint when two donation messages differ only by a line break and surrounding spaces")
        void normalizedMessage() {
            String path = "/api/channels/10/donations";

            assertThat(RequestFingerprint.of(path, new DonationRequest(300, "  안\n녕 ").canonical()))
                    .isEqualTo(RequestFingerprint.of(path, new DonationRequest(300, "안 녕").canonical()));
        }
    }
}
