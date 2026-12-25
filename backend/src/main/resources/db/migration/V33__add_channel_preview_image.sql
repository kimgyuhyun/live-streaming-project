-- 방송 카드에 썸네일 대신 보일 이미지의 이름(#178). 파일은 /channel-images/{이름}.jpg다. 올린 것이 없으면 NULL
ALTER TABLE channel ADD (preview_image VARCHAR2(22));
