package com.livestream.donation;

import java.util.List;
import java.util.Optional;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

// SQL은 resources/mapper/donation/PointMapper.xml
@Mapper
public interface PointMapper {

    Optional<Long> findHoldBalance(@Param("memberId") long memberId);

    Optional<Long> findEarnBalance(@Param("memberId") long memberId);

    Optional<Long> findHoldAccountId(@Param("memberId") long memberId);

    List<ChargeHistoryItem> findCharges(@Param("accountId") long accountId, @Param("period") HistoryPeriod period);

    // MERGE. 없으면 만들고 1, 있으면 0
    int createHoldAccountIfAbsent(@Param("memberId") long memberId);

    // 보유 포인트에 더한다. 상한을 넘으면 0행이라 accountId·balance가 null로 남는다
    void addToHold(HoldChange change);

    // 보유 포인트에서 뺀다(#73). 모자라거나 계정이 없으면 0행이라 accountId·balance가 null로 남는다
    void subtractFromHold(HoldChange change);

    // MERGE. 적립 계정이 없으면 만들고 1, 있으면 0
    int createEarnAccountIfAbsent(@Param("memberId") long memberId);

    // 적립 포인트에 더한다(#73). 상한이 없다
    void addToEarn(HoldChange change);

    long nextTransferId();

    void insertLedger(@Param("accountId") long accountId, @Param("transferId") long transferId,
                      @Param("kind") String kind, @Param("amount") long amount,
                      @Param("balanceAfter") long balanceAfter);
}
