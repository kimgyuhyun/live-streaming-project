-- 포인트 계정과 원장(#72, PRD donation D3). 계정 하나에 한 행, 원장은 계정별 증감 한 줄씩이고 지우거나 고치지 않는다.
-- 잔액 범위 CHECK는 동시 충전 재현(defect-repro)을 마친 뒤 다음 번호 마이그레이션으로 넣는다
CREATE TABLE point_account (
    id        NUMBER GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    member_id NUMBER       NOT NULL,
    -- HOLD 보유 / EARN 적립
    type      VARCHAR2(10) NOT NULL,
    balance   NUMBER(19)   DEFAULT 0 NOT NULL,
    CONSTRAINT uk_point_account_member_type UNIQUE (member_id, type),
    CONSTRAINT fk_point_account_member FOREIGN KEY (member_id) REFERENCES member (id)
);

CREATE TABLE point_ledger (
    id            NUMBER GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    account_id    NUMBER       NOT NULL,
    -- 한 번의 이동(충전 1줄, 후원 2줄)을 묶는 번호. point_transfer_seq
    transfer_id   NUMBER       NOT NULL,
    -- CHARGE · DONATE · RECEIVE
    kind          VARCHAR2(10) NOT NULL,
    -- 부호 있음(충전 +, 후원 -)
    amount        NUMBER(19)   NOT NULL,
    balance_after NUMBER(19)   NOT NULL,
    created_at    TIMESTAMP DEFAULT SYSTIMESTAMP NOT NULL,
    CONSTRAINT fk_point_ledger_account FOREIGN KEY (account_id) REFERENCES point_account (id)
);

-- 내역은 계정별 한 달 범위를 최근순으로 읽는다. 외래 키 색인도 겸한다(Oracle은 자동으로 만들지 않는다)
CREATE INDEX idx_point_ledger_account ON point_ledger (account_id, created_at, id);

CREATE SEQUENCE point_transfer_seq;
