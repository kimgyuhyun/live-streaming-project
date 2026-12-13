CREATE TABLE charge_payment (
    id                   NUMBER GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    payment_id           VARCHAR2(32 CHAR) NOT NULL,
    member_id            NUMBER NOT NULL,
    method               VARCHAR2(20 CHAR) NOT NULL,
    amount               NUMBER(19) NOT NULL,
    status               VARCHAR2(10 CHAR) NOT NULL,
    reject_reason        VARCHAR2(10 CHAR),
    cancel_attempts      NUMBER(10) DEFAULT 0 NOT NULL,
    registered_at        TIMESTAMP,
    cancel_requested_at  TIMESTAMP,
    last_cancel_at       TIMESTAMP,
    cancel_failed_at     TIMESTAMP,
    last_checked_at      TIMESTAMP,
    created_at           TIMESTAMP DEFAULT SYSTIMESTAMP NOT NULL,
    credited_at          TIMESTAMP,
    cancelled_at         TIMESTAMP,
    CONSTRAINT uk_charge_payment_id UNIQUE (payment_id),
    CONSTRAINT fk_charge_payment_member FOREIGN KEY (member_id) REFERENCES member (id),
    CONSTRAINT ck_charge_payment_method CHECK (method IN ('KAKAOPAY', 'TOSSPAYMENTS', 'NICEPAYMENTS')),
    CONSTRAINT ck_charge_payment_amount CHECK (amount BETWEEN 1000 AND 100000 AND MOD(amount, 1000) = 0),
    CONSTRAINT ck_charge_payment_status CHECK (status IN (
        'READY', 'FAILED', 'EXPIRED', 'CREDITED', 'CANCELLING', 'CANCELLED', 'REJECTING', 'REJECTED'
    )),
    CONSTRAINT ck_charge_payment_reason CHECK (reject_reason IN ('LIMIT', 'MISMATCH'))
);

ALTER TABLE point_ledger ADD charge_payment_id NUMBER;
ALTER TABLE point_ledger ADD CONSTRAINT fk_point_ledger_charge_payment
    FOREIGN KEY (charge_payment_id) REFERENCES charge_payment (id);

ALTER TABLE point_request DROP CONSTRAINT ck_point_request_kind;
ALTER TABLE point_request ADD CONSTRAINT ck_point_request_kind
    CHECK (kind IN ('CHARGE', 'DONATION', 'PAYMENT', 'CANCEL'));
