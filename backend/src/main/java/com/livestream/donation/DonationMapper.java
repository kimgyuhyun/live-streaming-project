package com.livestream.donation;

import java.util.List;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

// SQL은 resources/mapper/donation/DonationMapper.xml
@Mapper
public interface DonationMapper {

    // 만들어진 id를 donation에 채운다
    void insert(Donation donation);

    List<DonationHistoryItem> findSent(@Param("memberId") long memberId, @Param("period") HistoryPeriod period);

    List<ReceivedDonationItem> findReceived(@Param("channelId") long channelId, @Param("period") HistoryPeriod period);

    List<MonthlyDonationItem> findReceivedMonthly(@Param("channelId") long channelId,
                                                  @Param("period") HistoryPeriod period);

    DonationSummary findLiveSummary(long memberId);
}
