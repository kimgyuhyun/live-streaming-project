-- 후원 한 건(#73, PRD donation D3). 원장 두 줄(후원자 HOLD -, 스트리머 EARN +)과 같은 transfer_id로 같은 트랜잭션에서 쓴다
CREATE TABLE donation (
    id              NUMBER GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    transfer_id     NUMBER            NOT NULL,
    donor_member_id NUMBER            NOT NULL,
    channel_id      NUMBER            NOT NULL,
    broadcast_id    NUMBER            NOT NULL,
    amount          NUMBER(19)        NOT NULL,
    -- 정리한 메시지. 보이는 글자 100자 안, 코드 포인트 1,000개까지(1,000 × 4바이트 = VARCHAR2 한도 4,000바이트).
    -- 빈 메시지는 Oracle이 NULL로 저장한다
    message         VARCHAR2(1000 CHAR),
    -- 후원할 때의 닉네임(member.nickname과 같은 길이). 나중에 닉네임을 바꿔도 그대로다
    donor_nickname  VARCHAR2(12 CHAR) NOT NULL,
    created_at      TIMESTAMP DEFAULT SYSTIMESTAMP NOT NULL,
    CONSTRAINT uk_donation_transfer UNIQUE (transfer_id),
    CONSTRAINT fk_donation_donor FOREIGN KEY (donor_member_id) REFERENCES member (id),
    CONSTRAINT fk_donation_channel FOREIGN KEY (channel_id) REFERENCES channel (id),
    CONSTRAINT fk_donation_broadcast FOREIGN KEY (broadcast_id) REFERENCES broadcast (id)
);

-- 받은 후원·사용 내역은 채널·후원자별 한 달 범위를 최근순으로, 이번 방송 후원수는 방송별로 읽는다.
-- 외래 키 색인도 겸한다(Oracle은 자동으로 만들지 않는다)
CREATE INDEX idx_donation_channel ON donation (channel_id, created_at, id);
CREATE INDEX idx_donation_donor ON donation (donor_member_id, created_at, id);
CREATE INDEX idx_donation_broadcast ON donation (broadcast_id);
