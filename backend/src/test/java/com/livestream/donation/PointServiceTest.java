package com.livestream.donation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.willAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

import com.livestream.common.error.BusinessException;
import com.livestream.common.error.ErrorCode;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DuplicateKeyException;

class PointServiceTest {

    private static final long MEMBER_ID = 1L;
    private static final long ACCOUNT_ID = 30L;
    private static final long TRANSFER_ID = 700L;

    private PointMapper pointMapper;
    private PointService pointService;

    @BeforeEach
    void setUp() {
        pointMapper = mock(PointMapper.class);
        pointService = new PointService(pointMapper);
    }

    // addToHold가 RETURNING으로 채우는 값을 흉내 낸다. newBalance가 null이면 0행(상한 초과)
    private void holdUpdateReturns(Long newBalance) {
        given(pointMapper.nextTransferId()).willReturn(TRANSFER_ID);
        willAnswer(invocation -> {
            HoldChange change = invocation.getArgument(0);
            if (newBalance != null) {
                change.setAccountId(ACCOUNT_ID);
                change.setBalance(newBalance);
                change.setAvailableBalance(newBalance);
            }
            return null;
        }).given(pointMapper).addToHold(any(HoldChange.class));
    }

    @Nested
    @DisplayName("balance")
    class Balance {

        @Test
        @DisplayName("should return the hold balance when the member has a hold account")
        void returnsHoldBalance() {
            given(pointMapper.findHoldBalance(MEMBER_ID)).willReturn(Optional.of(12_000L));

            assertThat(pointService.balance(MEMBER_ID)).isEqualTo(12_000L);
        }

        @Test
        @DisplayName("should return 0 when the member has no hold account")
        void returnsZeroWithoutAccount() {
            given(pointMapper.findHoldBalance(MEMBER_ID)).willReturn(Optional.empty());

            assertThat(pointService.balance(MEMBER_ID)).isZero();
        }
    }

    @Nested
    @DisplayName("charge")
    class Charge {

        @Test
        @DisplayName("should return the amount and the new balance when the charge stays within 1,000,000")
        void returnsAmountAndBalance() {
            holdUpdateReturns(6_000L);

            assertThat(pointService.charge(MEMBER_ID, 5_000)).isEqualTo(new ChargeResponse(5_000, 6_000));
        }

        @Test
        @DisplayName("should write one CHARGE ledger line with the amount and the new balance when the charge succeeds")
        void writesChargeLedgerLine() {
            holdUpdateReturns(6_000L);

            pointService.charge(MEMBER_ID, 5_000);

            verify(pointMapper).insertLedger(ACCOUNT_ID, TRANSFER_ID, "CHARGE", 5_000, 6_000);
        }

        @Test
        @DisplayName("should still charge when creating the hold account hits a duplicate key")
        void chargesAfterDuplicateKey() {
            given(pointMapper.createHoldAccountIfAbsent(MEMBER_ID)).willThrow(new DuplicateKeyException("uk"));
            holdUpdateReturns(1_000L);

            assertThat(pointService.charge(MEMBER_ID, 1_000)).isEqualTo(new ChargeResponse(1_000, 1_000));
        }

        @Test
        @DisplayName("should throw INVALID_INPUT without touching the account when the amount is 999")
        void rejectsBelowMinimum() {
            assertThatThrownBy(() -> pointService.charge(MEMBER_ID, 999))
                    .isInstanceOf(BusinessException.class)
                    .extracting("code").isEqualTo(ErrorCode.INVALID_INPUT);
            verifyNoInteractions(pointMapper);
        }

        @Test
        @DisplayName("should throw INVALID_INPUT without touching the account when the amount is 1,500")
        void rejectsNonUnit() {
            assertThatThrownBy(() -> pointService.charge(MEMBER_ID, 1_500))
                    .isInstanceOf(BusinessException.class)
                    .extracting("code").isEqualTo(ErrorCode.INVALID_INPUT);
            verifyNoInteractions(pointMapper);
        }

        @Test
        @DisplayName("should throw INVALID_INPUT without touching the account when the amount is 100,001")
        void rejectsAboveMaximum() {
            assertThatThrownBy(() -> pointService.charge(MEMBER_ID, 100_001))
                    .isInstanceOf(BusinessException.class)
                    .extracting("code").isEqualTo(ErrorCode.INVALID_INPUT);
            verifyNoInteractions(pointMapper);
        }

        @Test
        @DisplayName("should throw POINT_BALANCE_LIMIT without writing a ledger line when the balance would exceed 1,000,000")
        void rejectsOverLimit() {
            holdUpdateReturns(null);

            assertThatThrownBy(() -> pointService.charge(MEMBER_ID, 10_000))
                    .isInstanceOf(BusinessException.class)
                    .extracting("code").isEqualTo(ErrorCode.POINT_BALANCE_LIMIT);
            verify(pointMapper, never()).insertLedger(anyLong(), anyLong(), anyString(), anyLong(), anyLong());
        }
    }
}
