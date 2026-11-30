package com.livestream.donation;

import com.livestream.common.error.BusinessException;
import com.livestream.common.error.ErrorCode;
import org.springframework.dao.DuplicateKeyException;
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

    // 계정 행이 없으면 0
    public long balance(long memberId) {
        return pointMapper.findHoldBalance(memberId).orElse(0L);
    }

    // [방어 전 — defect-repro] 읽고 Java에서 상한을 확인한 뒤 새 잔액으로 덮어쓴다
    @Transactional
    public ChargeResponse charge(long memberId, long amount) {
        if (amount < CHARGE_MIN || amount > CHARGE_MAX || amount % CHARGE_UNIT != 0) {
            throw new BusinessException(ErrorCode.INVALID_INPUT);
        }
        createHoldAccountIfAbsent(memberId);
        long accountId = pointMapper.findHoldAccountId(memberId);
        long next = pointMapper.findHoldBalance(memberId).orElse(0L) + amount;
        if (next > HOLD_MAX) {
            throw new BusinessException(ErrorCode.POINT_BALANCE_LIMIT);
        }
        pointMapper.setHoldBalance(accountId, next);
        pointMapper.insertLedger(accountId, pointMapper.nextTransferId(), "CHARGE", amount, next);
        return new ChargeResponse(amount, next);
    }

    // 같은 회원의 첫 충전이 동시에 오면 늦은 MERGE가 유니크 키에 걸린다. 이미 있는 것과 같다
    private void createHoldAccountIfAbsent(long memberId) {
        try {
            pointMapper.createHoldAccountIfAbsent(memberId);
        } catch (DuplicateKeyException alreadyCreated) {
            // 이미 있다
        }
    }
}
