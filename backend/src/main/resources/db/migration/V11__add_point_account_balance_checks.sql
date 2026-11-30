-- 포인트 잔액의 마지막 방어선(#72, PRD donation D3). 동시 충전 재현(defect-repro)을 마친 뒤 넣는다 —
-- 먼저 넣으면 방어 전 코드의 결함이 이 제약에 가려 수치로 남지 않는다.
-- 앱의 판정은 조건부 UPDATE(PointMapper.addToHold)가 한다. 이 제약은 SQL로 직접 고치는 것까지 막는다
ALTER TABLE point_account ADD CONSTRAINT ck_point_account_balance_min CHECK (balance >= 0);
ALTER TABLE point_account ADD CONSTRAINT ck_point_account_hold_max CHECK (type <> 'HOLD' OR balance <= 1000000);
