package com.livestream.donation;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

class HoldChangeTest {

    @Nested
    @DisplayName("getAvailableBalance")
    class GetAvailableBalance {

        @Test
        @DisplayName("should stay null instead of returning the ledger balance when the mapper did not fill the available balance")
        void doesNotFallBackToLedgerBalance() {
            HoldChange change = new HoldChange(1L, 1_000);
            change.setBalance(5_000L);

            assertThat(change.getAvailableBalance()).isNull();
        }
    }
}
