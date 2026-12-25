-- 채널에 올린 이미지의 이름(#177). 파일은 /channel-images/{이름}.jpg다. 올린 것이 없으면 NULL
ALTER TABLE channel ADD (
    profile_image VARCHAR2(22),
    banner_image  VARCHAR2(22)
);
