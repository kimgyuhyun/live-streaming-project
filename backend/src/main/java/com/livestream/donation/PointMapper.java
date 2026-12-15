package com.livestream.donation;

import java.util.List;
import java.util.Optional;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

// SQL은 resources/mapper/donation/PointMapper.xml
@Mapper
public interface PointMapper {

    Optional<Long> findHoldBalance(@Param("memberId") long memberId);

    Optional<Long> findTotalHoldBalance(@Param("memberId") long memberId);

    Optional<Long> findEarnBalance(@Param("memberId") long memberId);

    Optional<Long> findHoldAccountId(@Param("memberId") long memberId);

    List<ChargeHistoryItem> findCharges(@Param("memberId") long memberId, @Param("period") HistoryPeriod period,
                                        @Param("cursor") HistoryPeriod.ChargeCursor cursor);

    // MERGE. 없으면 만들고 1, 있으면 0
    int createHoldAccountIfAbsent(@Param("memberId") long memberId);

    // 보유 포인트에 더한다. 상한을 넘으면 0행이라 accountId·balance가 null로 남는다
    void addToHold(HoldChange change);

    // 보유 포인트에서 뺀다(#73). 모자라거나 계정이 없으면 0행이라 accountId·balance가 null로 남는다
    void subtractFromHold(HoldChange change);

    int reserveHold(@Param("memberId") long memberId, @Param("amount") long amount);

    int releaseHold(@Param("memberId") long memberId, @Param("amount") long amount);

    void subtractReservedHold(HoldChange change);

    // MERGE. 적립 계정이 없으면 만들고 1, 있으면 0
    int createEarnAccountIfAbsent(@Param("memberId") long memberId);

    // 그 회원 EARN 계정에 슬롯 0..slotCount-1을 만든다(#97)
    int createEarnSlots(@Param("memberId") long memberId, @Param("slotCount") int slotCount);

    // 적립 포인트에 더한다(#73). 상한이 없다
    void addToEarn(EarnChange change);

    long nextTransferId();

    void insertLedger(@Param("accountId") long accountId, @Param("transferId") long transferId,
                      @Param("kind") String kind, @Param("amount") long amount,
                      @Param("balanceAfter") long balanceAfter);

    void insertPaymentCharge(@Param("accountId") long accountId, @Param("transferId") long transferId,
                             @Param("amount") long amount, @Param("balanceAfter") long balanceAfter,
                             @Param("chargePaymentId") long chargePaymentId);

    void insertPaymentCancellation(@Param("accountId") long accountId, @Param("transferId") long transferId,
                                   @Param("amount") long amount, @Param("balanceAfter") long balanceAfter,
                                   @Param("chargePaymentId") long chargePaymentId);

    // 원장 대조 대상 계정 수(#80). recentOnly면 최근 70분 안에 원장이 움직인 계정만
    long countLedgerAccounts(@Param("recentOnly") boolean recentOnly);

    // 잔액과 원장 합이 다른 계정(#80). 한 문장이라 같은 시점으로 읽는다
    List<LedgerMismatch> findLedgerMismatches(@Param("recentOnly") boolean recentOnly);

    default List<LedgerReconcileResult.ChargeMismatch> findChargeMismatches(@Param("recentOnly") boolean recentOnly) {
        throw new UnsupportedOperationException("not implemented");
    }
}
