package com.livestream.donation;

import com.livestream.channel.ChannelMapper;
import com.livestream.common.error.BusinessException;
import com.livestream.common.error.ErrorCode;
import org.springframework.stereotype.Service;

@Service
class StudioRevenueService {

    private final PointMapper pointMapper;
    private final ChannelMapper channelMapper;
    private final DonationMapper donationMapper;

    StudioRevenueService(PointMapper pointMapper, ChannelMapper channelMapper, DonationMapper donationMapper) {
        this.pointMapper = pointMapper;
        this.channelMapper = channelMapper;
        this.donationMapper = donationMapper;
    }

    EarningsResponse earnings(long memberId) {
        return new EarningsResponse(pointMapper.findEarnBalance(memberId).orElse(0L));
    }

    DonationSummary donationSummary(long memberId) {
        return donationMapper.findLiveSummary(memberId);
    }

    HistoryPage<ReceivedDonationItem> donations(long memberId, HistoryPeriod period) {
        return HistoryPage.from(donationMapper.findReceived(channelId(memberId), period));
    }

    // 한 해는 많아야 12줄이라 다음 페이지가 없다
    HistoryPage<MonthlyDonationItem> monthlyDonations(long memberId, HistoryPeriod year) {
        return new HistoryPage<>(donationMapper.findReceivedMonthly(channelId(memberId), year), false);
    }

    private long channelId(long memberId) {
        return channelMapper.findByMemberId(memberId)
                .orElseThrow(() -> new BusinessException(ErrorCode.CHANNEL_NOT_FOUND))
                .getId();
    }
}
