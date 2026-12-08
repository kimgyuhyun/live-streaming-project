-- 스튜디오 라이브 분석의 채널·시작 시각 범위 조회와 channel_id 외래 키에 함께 쓴다.
CREATE INDEX idx_broadcast_channel_started ON broadcast (channel_id, started_at) ONLINE;
