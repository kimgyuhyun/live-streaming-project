CREATE SEQUENCE community_post_seq;

CREATE TABLE community_post (
    id NUMBER DEFAULT community_post_seq.NEXTVAL PRIMARY KEY,
    channel_id NUMBER NOT NULL REFERENCES channel(id),
    body CLOB NOT NULL,
    created_at TIMESTAMP WITH TIME ZONE DEFAULT SYSTIMESTAMP NOT NULL,
    edited_at TIMESTAMP WITH TIME ZONE,
    version NUMBER DEFAULT 1 NOT NULL,
    like_count NUMBER DEFAULT 0 NOT NULL CHECK (like_count >= 0),
    comment_count NUMBER DEFAULT 0 NOT NULL CHECK (comment_count >= 0)
);
CREATE INDEX ix_community_post_channel ON community_post(channel_id,created_at,id);

CREATE TABLE community_post_like (
    post_id NUMBER NOT NULL REFERENCES community_post(id),
    member_id NUMBER NOT NULL REFERENCES member(id),
    CONSTRAINT pk_community_post_like PRIMARY KEY(post_id,member_id)
);
CREATE INDEX ix_community_like_member ON community_post_like(member_id);

CREATE TABLE community_request (
    member_id NUMBER NOT NULL REFERENCES member(id),
    kind VARCHAR2(12) NOT NULL,
    request_key VARCHAR2(36),
    fingerprint VARCHAR2(64),
    processed_at TIMESTAMP WITH TIME ZONE,
    result_code VARCHAR2(40),
    post_id NUMBER REFERENCES community_post(id),
    comment_id NUMBER,
    restriction_end TIMESTAMP WITH TIME ZONE,
    success_at TIMESTAMP WITH TIME ZONE
);
-- 수정 성공은 횟수만 기록하므로 등록 번호가 있는 요청에만 유일성을 적용한다.
CREATE UNIQUE INDEX uq_community_request ON community_request(
    CASE WHEN request_key IS NOT NULL THEN member_id END,
    CASE WHEN request_key IS NOT NULL THEN kind END,
    request_key
);
CREATE INDEX ix_community_request_member ON community_request(member_id,kind,success_at);
CREATE INDEX ix_community_request_post ON community_request(post_id);
