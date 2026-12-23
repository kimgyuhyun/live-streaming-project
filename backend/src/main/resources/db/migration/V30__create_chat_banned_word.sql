-- 금칙어(#171, PRD chat 작은 결정). 100개 제한은 채널 행을 잠그고 세어 지킨다(ChatBannedWordService)
CREATE TABLE chat_banned_word (
    id              NUMBER GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    channel_id      NUMBER             NOT NULL,
    -- 화면에서는 보이는 글자 20자까지다. 결합 문자를 남용하면 그 안에서도 길어진다
    word            VARCHAR2(200 CHAR) NOT NULL,
    -- 비교용. NFC로 바꾸면 코드 포인트가 세 배까지 늘 수 있다
    normalized_word VARCHAR2(600 CHAR) NOT NULL,
    CONSTRAINT uk_chat_banned_word UNIQUE (channel_id, normalized_word),
    CONSTRAINT fk_chat_banned_word_channel FOREIGN KEY (channel_id) REFERENCES channel (id)
);
