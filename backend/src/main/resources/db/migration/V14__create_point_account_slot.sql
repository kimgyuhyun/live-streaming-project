-- 적립 계정을 슬롯 16개로 나눈다(#97, PRD donation D4 대비책 B). 적립 포인트 = 슬롯 합.
-- 인기 채널의 후원이 EARN 행 하나의 잠금 앞에 줄을 서던 것을 슬롯 16개로 나눠 줄인다(issue-81.md 측정)
CREATE TABLE point_account_slot (
    account_id NUMBER     NOT NULL,
    slot       NUMBER(2)  NOT NULL,
    balance    NUMBER(19) DEFAULT 0 NOT NULL,
    -- 외래 키 색인을 겸한다(Oracle은 자동으로 만들지 않는다)
    CONSTRAINT pk_point_account_slot PRIMARY KEY (account_id, slot),
    CONSTRAINT fk_point_account_slot_account FOREIGN KEY (account_id) REFERENCES point_account (id),
    CONSTRAINT ck_point_account_slot_balance CHECK (balance >= 0),
    CONSTRAINT ck_point_account_slot_range CHECK (slot BETWEEN 0 AND 15)
);

-- 행이 있는 DB: 기존 적립 계정마다 슬롯 16개를 만들고 기존 잔액을 슬롯 0으로 옮긴다. 계정 행은 0으로 둔다
-- (적립 포인트 = 계정 행 + 슬롯 합이라 옮기기 전후 값이 같다)
INSERT INTO point_account_slot (account_id, slot, balance)
SELECT a.id, s.n, CASE WHEN s.n = 0 THEN a.balance ELSE 0 END
FROM point_account a
CROSS JOIN (SELECT LEVEL - 1 AS n FROM dual CONNECT BY LEVEL <= 16) s
WHERE a.type = 'EARN';

UPDATE point_account SET balance = 0 WHERE type = 'EARN';
