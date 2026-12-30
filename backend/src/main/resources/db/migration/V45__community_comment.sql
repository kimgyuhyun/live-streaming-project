CREATE SEQUENCE community_comment_seq;

CREATE TABLE community_comment (
    id NUMBER DEFAULT community_comment_seq.NEXTVAL PRIMARY KEY,
    post_id NUMBER NOT NULL REFERENCES community_post(id),
    parent_id NUMBER REFERENCES community_comment(id),
    member_id NUMBER NOT NULL REFERENCES member(id),
    body VARCHAR2(4000 BYTE) NOT NULL,
    created_at TIMESTAMP WITH TIME ZONE NOT NULL,
    edited_at TIMESTAMP WITH TIME ZONE,
    deleted_at TIMESTAMP WITH TIME ZONE,
    version NUMBER DEFAULT 1 NOT NULL
);

CREATE INDEX ix_community_comment_post ON community_comment(post_id,parent_id,created_at,id);
CREATE INDEX ix_community_comment_parent ON community_comment(parent_id);
CREATE INDEX ix_community_comment_member ON community_comment(member_id);
