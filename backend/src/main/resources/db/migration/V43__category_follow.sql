CREATE TABLE category_follow (
    member_id NUMBER NOT NULL,
    category_id NUMBER NOT NULL,
    CONSTRAINT pk_category_follow PRIMARY KEY (member_id, category_id),
    created_at TIMESTAMP WITH TIME ZONE DEFAULT SYSTIMESTAMP NOT NULL,
    CONSTRAINT fk_category_follow_member FOREIGN KEY (member_id) REFERENCES member (id),
    CONSTRAINT fk_category_follow_category FOREIGN KEY (category_id) REFERENCES category (id)
);

CREATE INDEX ix_category_follow_category ON category_follow (category_id);
