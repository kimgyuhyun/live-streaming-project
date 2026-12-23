CREATE TABLE chat_setting (
    channel_id        NUMBER NOT NULL,
    audience          VARCHAR2(9 CHAR) DEFAULT 'ALL' NOT NULL,
    slow_mode_enabled NUMBER(1) DEFAULT 0 NOT NULL,
    slow_mode_seconds NUMBER(2) DEFAULT 5 NOT NULL,
    CONSTRAINT pk_chat_setting PRIMARY KEY (channel_id),
    CONSTRAINT fk_chat_setting_channel FOREIGN KEY (channel_id) REFERENCES channel (id),
    CONSTRAINT ck_chat_setting_audience CHECK (audience IN ('ALL', 'FOLLOWERS')),
    CONSTRAINT ck_chat_setting_enabled CHECK (slow_mode_enabled IN (0, 1)),
    CONSTRAINT ck_chat_setting_seconds CHECK (slow_mode_seconds IN (3, 5, 10, 30, 60))
);
