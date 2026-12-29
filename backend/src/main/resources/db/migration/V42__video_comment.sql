CREATE SEQUENCE video_comment_seq;

CREATE TABLE video_comment (
    id NUMBER DEFAULT video_comment_seq.NEXTVAL PRIMARY KEY,
    video_id NUMBER NOT NULL REFERENCES video(id),
    parent_id NUMBER REFERENCES video_comment(id),
    member_id NUMBER NOT NULL REFERENCES member(id),
    body VARCHAR2(4000 BYTE) NOT NULL,
    created_at TIMESTAMP WITH TIME ZONE NOT NULL,
    edited_at TIMESTAMP WITH TIME ZONE,
    deleted_at TIMESTAMP WITH TIME ZONE,
    version NUMBER DEFAULT 1 NOT NULL
);

CREATE INDEX ix_comment_video ON video_comment(video_id,parent_id,created_at,id);
CREATE INDEX ix_comment_parent ON video_comment(parent_id);
CREATE INDEX ix_comment_member ON video_comment(member_id);

-- 영상이 지워진 뒤에도 최근 성공의 회원과 시각은 유지한다.
CREATE TABLE video_comment_request (
    member_id NUMBER NOT NULL REFERENCES member(id),
    video_id NUMBER REFERENCES video(id),
    processed_at TIMESTAMP WITH TIME ZONE,
    request_key VARCHAR2(36),
    fingerprint VARCHAR2(64),
    result_code VARCHAR2(40),
    comment_id NUMBER REFERENCES video_comment(id),
    restriction_end TIMESTAMP WITH TIME ZONE,
    success_at TIMESTAMP WITH TIME ZONE
);

CREATE INDEX ix_comment_request_video ON video_comment_request(video_id);
CREATE INDEX ix_comment_request_member ON video_comment_request(member_id,success_at);
CREATE INDEX ix_comment_request_comment ON video_comment_request(comment_id);

CREATE UNIQUE INDEX uk_video_comment_request ON video_comment_request(
    CASE WHEN request_key IS NOT NULL THEN member_id END,
    CASE WHEN request_key IS NOT NULL THEN request_key END
);
