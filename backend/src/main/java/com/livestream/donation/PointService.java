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

    boolean canCharge(long memberId, long amount) {
        return pointMapper.findTotalHoldBalance(memberId).orElse(0L) <= HOLD_MAX - amount;
    }

    // 보유 계정을 만들고(없으면) 상한 안에서만 더한 뒤, 같은 트랜잭션에서 원장 CHARGE 한 줄을 쓴다.
    // 상한 판정은 UPDATE의 WHERE가 한다 — 동시 충전도 1,000,000을 넘지 않는다(PRD D1)
    @Transactional
    public ChargeResponse charge(long memberId, long amount) {
        if (amount < CHARGE_MIN || amount > CHARGE_MAX || amount % CHARGE_UNIT != 0) {
            throw new BusinessException(ErrorCode.INVALID_INPUT);
        }
        createHoldAccountIfAbsent(memberId);
        HoldChange change = new HoldChange(memberId, amount);
        pointMapper.addToHold(change);
        if (change.getBalance() == null) {
            throw new BusinessException(ErrorCode.POINT_BALANCE_LIMIT);
        }
        pointMapper.insertLedger(change.getAccountId(), pointMapper.nextTransferId(), "CHARGE", amount, change.getBalance());
        return new ChargeResponse(amount, change.getAvailableBalance());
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
