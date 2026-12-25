-- 시청자수·재생수·시청 시간(초). 방송이 끝날 때 한 번 남긴다(PRD viewer V9). NULL은 세지 못한 방송이다
ALTER TABLE broadcast ADD (
    viewers       NUMBER,
    plays         NUMBER,
    watch_seconds NUMBER
);
