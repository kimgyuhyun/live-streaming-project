package com.livestream.donation;

import java.util.List;
import org.springframework.stereotype.Service;

@Service
class PointHistoryService {

    private final PointMapper pointMapper;
    private final DonationMapper donationMapper;

    PointHistoryService(PointMapper pointMapper, DonationMapper donationMapper) {
        this.pointMapper = pointMapper;
        this.donationMapper = donationMapper;
    }

    HistoryPage<ChargeHistoryItem> charges(long memberId, HistoryPeriod period) {
        List<ChargeHistoryItem> rows = pointMapper.findHoldAccountId(memberId)
                .map(accountId -> pointMapper.findCharges(accountId, period))
                .orElseGet(List::of);
        return HistoryPage.from(rows);
    }

    HistoryPage<DonationHistoryItem> donations(long memberId, HistoryPeriod period) {
        return HistoryPage.from(donationMapper.findSent(memberId, period));
    }
}
