package com.livestream.donation;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

// 포인트 충전·보유 포인트(#72, PRD donation D1·D3)
@Service
public class PointService {

    public static final long CHARGE_MIN = 1_000;
    public static final long CHARGE_MAX = 100_000;
    public static final long CHARGE_UNIT = 1_000;
    public static final long HOLD_MAX = 1_000_000;

    private final PointMapper pointMapper;

    public PointService(PointMapper pointMapper) {
        this.pointMapper = pointMapper;
    }

    public long balance(long memberId) {
        throw new UnsupportedOperationException("not implemented");
    }

    @Transactional
    public ChargeResponse charge(long memberId, long amount) {
        throw new UnsupportedOperationException("not implemented");
    }
}
