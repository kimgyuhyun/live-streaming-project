CREATE TABLE channel_tag (
    channel_id NUMBER            NOT NULL,
    sort_order NUMBER            NOT NULL,
    name       VARCHAR2(15 CHAR) NOT NULL,
    CONSTRAINT pk_channel_tag PRIMARY KEY (channel_id, sort_order),
    CONSTRAINT fk_channel_tag_channel FOREIGN KEY (channel_id) REFERENCES channel (id)
);

CREATE UNIQUE INDEX uk_channel_tag_name ON channel_tag (channel_id, LOWER(name));
