CREATE TABLE channel_link (
    channel_id NUMBER        NOT NULL,
    sort_order NUMBER        NOT NULL,
    url        VARCHAR2(300) NOT NULL,
    CONSTRAINT pk_channel_link PRIMARY KEY (channel_id, sort_order),
    CONSTRAINT fk_channel_link_channel FOREIGN KEY (channel_id) REFERENCES channel (id)
);
