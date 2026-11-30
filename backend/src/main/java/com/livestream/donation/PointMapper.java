package com.livestream.donation;

import java.util.Optional;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

// SQL은 resources/mapper/donation/PointMapper.xml
@Mapper
public interface PointMapper {

    Optional<Long> findHoldBalance(@Param("memberId") long memberId);

    // MERGE. 없으면 만들고 1, 있으면 0
    int createHoldAccountIfAbsent(@Param("memberId") long memberId);

    // 보유 포인트에 더한다. 상한을 넘으면 0행이라 accountId·balance가 null로 남는다
    void addToHold(HoldChange change);

    // [방어 전 — defect-repro 재현용, 방어를 넣으면 지운다]
    long findHoldAccountId(@Param("memberId") long memberId);

    // [방어 전 — defect-repro 재현용, 방어를 넣으면 지운다]
    void setHoldBalance(@Param("accountId") long accountId, @Param("balance") long balance);

    long nextTransferId();

    void insertLedger(@Param("accountId") long accountId, @Param("transferId") long transferId,
                      @Param("kind") String kind, @Param("amount") long amount,
                      @Param("balanceAfter") long balanceAfter);
}
