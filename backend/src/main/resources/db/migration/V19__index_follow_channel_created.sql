-- 팔로워 목록의 채널·최근 순 조회와 channel_id 외래 키에 함께 쓴다.
CREATE INDEX idx_follow_channel_created ON follow (channel_id, created_at, member_id) ONLINE;
DROP INDEX idx_follow_channel;
