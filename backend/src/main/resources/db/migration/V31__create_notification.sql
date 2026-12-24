ALTER TABLE follow ADD (notify_since TIMESTAMP DEFAULT SYSTIMESTAMP);
CREATE INDEX ix_broadcast_started ON broadcast (started_at) ONLINE;

CREATE TABLE broadcast_notice (
    broadcast_id NUMBER NOT NULL,
    channel_id   NUMBER NOT NULL,
    title        VARCHAR2(50 CHAR),
    started_at   TIMESTAMP NOT NULL,
    created_at   TIMESTAMP DEFAULT SYSTIMESTAMP NOT NULL,
    CONSTRAINT pk_broadcast_notice PRIMARY KEY (broadcast_id),
    CONSTRAINT fk_notice_broadcast FOREIGN KEY (broadcast_id) REFERENCES broadcast (id)
);

CREATE TABLE notification (
    member_id    NUMBER NOT NULL,
    broadcast_id NUMBER NOT NULL,
    created_at   TIMESTAMP DEFAULT SYSTIMESTAMP NOT NULL,
    read_at      TIMESTAMP,
    CONSTRAINT pk_notification PRIMARY KEY (member_id, broadcast_id),
    CONSTRAINT fk_notification_member FOREIGN KEY (member_id) REFERENCES member (id),
    CONSTRAINT fk_notification_notice FOREIGN KEY (broadcast_id) REFERENCES broadcast_notice (broadcast_id)
);

-- 읽은 행은 두 값 모두 NULL이라 Oracle 색인에 들어가지 않는다.
CREATE INDEX ix_notification_unread ON notification (
    CASE WHEN read_at IS NULL THEN member_id END,
    CASE WHEN read_at IS NULL THEN broadcast_id END
);
CREATE INDEX ix_notification_broadcast ON notification (broadcast_id, member_id);
