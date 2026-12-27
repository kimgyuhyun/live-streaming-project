ALTER TABLE channel ADD replay_setting VARCHAR2(6) DEFAULT 'AUTO' NOT NULL
    CONSTRAINT ck_channel_replay CHECK (replay_setting IN ('AUTO','REVIEW','NONE'));
ALTER TABLE broadcast ADD replay_setting VARCHAR2(6)
    CONSTRAINT ck_broadcast_replay CHECK (replay_setting IN ('AUTO','REVIEW','NONE'));

CREATE TABLE video (
    id NUMBER GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    channel_id NUMBER NOT NULL,
    broadcast_id NUMBER,
    kind VARCHAR2(10) NOT NULL,
    status VARCHAR2(12) NOT NULL,
    is_public NUMBER(1) DEFAULT 0 NOT NULL,
    published_at TIMESTAMP,
    title VARCHAR2(50 CHAR) NOT NULL,
    category_id NUMBER,
    duration_seconds NUMBER,
    size_bytes NUMBER DEFAULT 0 NOT NULL,
    object_name VARCHAR2(80) NOT NULL,
    image_name VARCHAR2(26),
    partial NUMBER(1) DEFAULT 0 NOT NULL,
    views NUMBER DEFAULT 0 NOT NULL,
    failure_reason VARCHAR2(32),
    attempts NUMBER DEFAULT 0 NOT NULL,
    next_attempt_at TIMESTAMP,
    claim_token VARCHAR2(36),
    claim_expires_at TIMESTAMP,
    recording_started_at TIMESTAMP,
    recording_stopped_at TIMESTAMP,
    recorded_from TIMESTAMP(3) WITH TIME ZONE,
    processing_base_at TIMESTAMP,
    created_at TIMESTAMP DEFAULT SYSTIMESTAMP NOT NULL,
    updated_at TIMESTAMP DEFAULT SYSTIMESTAMP NOT NULL,
    CONSTRAINT fk_video_channel FOREIGN KEY(channel_id) REFERENCES channel(id),
    CONSTRAINT fk_video_broadcast FOREIGN KEY(broadcast_id) REFERENCES broadcast(id),
    CONSTRAINT fk_video_category FOREIGN KEY(category_id) REFERENCES category(id),
    CONSTRAINT uk_video_broadcast UNIQUE(broadcast_id),
    CONSTRAINT uk_video_object UNIQUE(object_name),
    CONSTRAINT ck_video_status CHECK (status IN ('RECORDING','PROCESSING','READY','FAILED','UPLOADING','DELETING')),
    CONSTRAINT ck_video_kind CHECK (kind IN ('REPLAY','UPLOAD')),
    CONSTRAINT ck_video_public CHECK (is_public IN (0,1)),
    CONSTRAINT ck_video_partial CHECK (partial IN (0,1))
);

CREATE INDEX ix_video_category ON video(category_id);
CREATE INDEX ix_video_channel ON video(channel_id,status,is_public,published_at,id);
CREATE INDEX ix_video_public ON video(status,is_public,published_at,id);
CREATE INDEX ix_video_work ON video(CASE WHEN status='PROCESSING' THEN next_attempt_at END);

CREATE TABLE video_tag (
    video_id NUMBER NOT NULL,
    sort_order NUMBER NOT NULL,
    name VARCHAR2(15 CHAR) NOT NULL,
    CONSTRAINT pk_video_tag PRIMARY KEY(video_id,sort_order),
    CONSTRAINT fk_video_tag_video FOREIGN KEY(video_id) REFERENCES video(id)
);
CREATE UNIQUE INDEX uk_video_tag_name ON video_tag(video_id,LOWER(name));
