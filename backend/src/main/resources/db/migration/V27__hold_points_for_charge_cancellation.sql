ALTER TABLE point_account ADD (held NUMBER(19) DEFAULT 0 NOT NULL);
ALTER TABLE point_account ADD CONSTRAINT ck_point_account_held CHECK (held >= 0 AND balance >= held);

-- Oracle에서는 함수 기반 색인에 쓰이는 컬럼의 길이를 바로 바꿀 수 없다.
DROP INDEX uk_point_ledger_charge_payment;
ALTER TABLE point_ledger MODIFY (kind VARCHAR2(20));
CREATE UNIQUE INDEX uk_point_ledger_charge_payment ON point_ledger (
    CASE WHEN charge_payment_id IS NOT NULL THEN charge_payment_id END,
    CASE WHEN charge_payment_id IS NOT NULL THEN kind END
);
