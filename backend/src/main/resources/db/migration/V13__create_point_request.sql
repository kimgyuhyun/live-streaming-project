-- 같은 충전·후원 요청 판별(#74, PRD donation D2). 화면이 누를 때 만든 Idempotency-Key를 회원과 함께 유일하게 둔다.
-- 선점(PROCESSING, lease_until = 지금 + 30초) → 본 처리와 같은 트랜잭션에서 DONE·응답 저장. 24시간 지나면 주기 작업이 지운다
CREATE TABLE point_request (
    id              NUMBER GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    member_id       NUMBER             NOT NULL,
    -- 소문자로 맞춘 UUID 문자열
    request_key     VARCHAR2(36)       NOT NULL,
    kind            VARCHAR2(10)       NOT NULL,
    -- SHA-256(경로 + 정규화한 본문) 16진수
    fingerprint     CHAR(64)           NOT NULL,
    status          VARCHAR2(10)       NOT NULL,
    lease_until     TIMESTAMP          NOT NULL,
    response_status NUMBER(3),
    -- 저장한 응답 JSON. 충전·후원 응답과 {code, message}는 수백 바이트다
    response_body   VARCHAR2(1000 CHAR),
    created_at      TIMESTAMP DEFAULT SYSTIMESTAMP NOT NULL,
    -- 키 단독이 아니라 회원과 함께(표준 6절). 앞 컬럼이 member_id라 외래 키 색인을 겸한다
    CONSTRAINT uk_point_request_key UNIQUE (member_id, request_key),
    CONSTRAINT fk_point_request_member FOREIGN KEY (member_id) REFERENCES member (id),
    CONSTRAINT ck_point_request_kind CHECK (kind IN ('CHARGE', 'DONATION')),
    CONSTRAINT ck_point_request_status CHECK (status IN ('PROCESSING', 'DONE'))
);

-- 24시간 지난 기록 지우기가 created_at 범위로 찾는다
CREATE INDEX idx_point_request_created ON point_request (created_at);
