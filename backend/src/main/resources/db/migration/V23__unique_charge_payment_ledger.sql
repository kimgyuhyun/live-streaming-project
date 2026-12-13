-- 결제에 연결된 같은 종류의 원장 기록은 한 줄만 허용한다. 무료 충전과 후원은 두 색인 식이 모두 NULL이다.
CREATE UNIQUE INDEX uk_point_ledger_charge_payment ON point_ledger (
    CASE WHEN charge_payment_id IS NOT NULL THEN charge_payment_id END,
    CASE WHEN charge_payment_id IS NOT NULL THEN kind END
);
