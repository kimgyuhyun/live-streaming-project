CREATE TABLE watch_history (
    member_id NUMBER NOT NULL,
    video_id NUMBER NOT NULL,
    position_seconds NUMBER NOT NULL,
    watched_at TIMESTAMP(6) DEFAULT SYSTIMESTAMP NOT NULL,
    CONSTRAINT pk_watch_history PRIMARY KEY (member_id,video_id),
    CONSTRAINT fk_watch_history_member FOREIGN KEY (member_id) REFERENCES member(id),
    CONSTRAINT fk_watch_history_video FOREIGN KEY (video_id) REFERENCES video(id),
    CONSTRAINT ck_watch_history_position CHECK (position_seconds >= 0)
);
CREATE INDEX ix_watch_history_video ON watch_history(video_id);
CREATE INDEX ix_watch_history_recent ON watch_history(member_id,watched_at,video_id) ONLINE;
