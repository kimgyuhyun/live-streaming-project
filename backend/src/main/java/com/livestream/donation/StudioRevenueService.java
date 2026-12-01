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
        long channelId = channelMapper.findByMemberId(memberId)
                .orElseThrow(() -> new BusinessException(ErrorCode.CHANNEL_NOT_FOUND))
                .getId();
        return HistoryPage.from(donationMapper.findReceived(channelId, period));
    }
}
