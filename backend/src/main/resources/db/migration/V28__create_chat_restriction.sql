-- 활동 제한(#169, PRD chat 작은 결정). 회원과 채널마다 한 행이고, 다시 막으면 덮어쓰고 풀면 지운다.
-- 시각은 UTC다. expires_at이 NULL이면 영구이고, 지난 행은 지우지 않고 조회에서 뺀다
CREATE TABLE chat_restriction (
    channel_id    NUMBER NOT NULL,
    member_id     NUMBER NOT NULL,
    -- 화면에서는 보이는 글자 100자까지다. 결합 문자를 남용하면 그 안에서도 길어져 donation.message와 같이 넉넉히 둔다
    reason        VARCHAR2(1000 CHAR),
    restricted_at TIMESTAMP NOT NULL,
    expires_at    TIMESTAMP,
    CONSTRAINT pk_chat_restriction PRIMARY KEY (channel_id, member_id),
    CONSTRAINT fk_chat_restriction_channel FOREIGN KEY (channel_id) REFERENCES channel (id),
    CONSTRAINT fk_chat_restriction_member FOREIGN KEY (member_id) REFERENCES member (id)
);

CREATE INDEX idx_chat_restriction_member ON chat_restriction (member_id);
