package com.livestream.donation;

import org.springframework.stereotype.Service;

@Service
class PointHistoryService {

    private final PointMapper pointMapper;
    private final DonationMapper donationMapper;

    PointHistoryService(PointMapper pointMapper, DonationMapper donationMapper) {
        this.pointMapper = pointMapper;
        this.donationMapper = donationMapper;
    }

    HistoryPage<ChargeHistoryItem> charges(long memberId, HistoryPeriod period, HistoryPeriod.ChargeCursor cursor) {
        return HistoryPage.from(pointMapper.findCharges(memberId, period, cursor));
    }

    HistoryPage<DonationHistoryItem> donations(long memberId, HistoryPeriod period) {
        return HistoryPage.from(donationMapper.findSent(memberId, period));
    }
}
