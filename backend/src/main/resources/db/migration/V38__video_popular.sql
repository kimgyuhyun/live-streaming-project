CREATE INDEX ix_video_popular ON video(status,is_public,views,published_at,id) ONLINE;
