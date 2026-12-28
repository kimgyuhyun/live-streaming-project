CREATE TABLE chat_message (
    video_id NUMBER NOT NULL,
    sent_ms NUMBER(19) NOT NULL,
    seq NUMBER(19) NOT NULL,
    member_id NUMBER NOT NULL,
    nickname VARCHAR2(12 CHAR) NOT NULL,
    text VARCHAR2(4000 BYTE) NOT NULL,
    streamer NUMBER(1) NOT NULL,
    CONSTRAINT pk_chat_message PRIMARY KEY (video_id, sent_ms, seq),
    CONSTRAINT fk_chat_message_video FOREIGN KEY (video_id) REFERENCES video(id),
    CONSTRAINT ck_chat_message_streamer CHECK (streamer IN (0,1))
) ORGANIZATION INDEX OVERFLOW;

CREATE TABLE chat_hidden (
    channel_id NUMBER NOT NULL,
    member_id NUMBER NOT NULL,
    hidden_until TIMESTAMP NOT NULL,
    CONSTRAINT pk_chat_hidden PRIMARY KEY (channel_id, member_id)
);

INSERT INTO chat_hidden(channel_id, member_id, hidden_until)
SELECT channel_id, member_id, restricted_at FROM chat_restriction;
