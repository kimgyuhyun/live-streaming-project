CREATE UNIQUE INDEX uk_video_upload_channel ON video(CASE WHEN status='UPLOADING' THEN channel_id END);

ALTER TABLE video ADD copy_name VARCHAR2(80);
