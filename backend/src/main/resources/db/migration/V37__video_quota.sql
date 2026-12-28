CREATE TABLE video_quota (
    kind VARCHAR2(10) PRIMARY KEY
);

INSERT INTO video_quota(kind) VALUES ('REPLAY');
INSERT INTO video_quota(kind) VALUES ('UPLOAD');
INSERT INTO video_quota(kind) VALUES ('RECORDING');

ALTER TABLE video ADD source_released NUMBER(1) DEFAULT 0 NOT NULL;
UPDATE video SET source_released=1 WHERE status='READY' OR failure_reason='NO_RECORDING';

CREATE INDEX ix_video_delete_work ON video(CASE WHEN status='DELETING' THEN next_attempt_at END);
CREATE INDEX ix_video_studio ON video(channel_id,created_at,id);
