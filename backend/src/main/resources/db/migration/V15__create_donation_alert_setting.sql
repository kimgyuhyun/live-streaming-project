CREATE TABLE donation_alert_setting (
    channel_id    NUMBER                   NOT NULL,
    sound_enabled NUMBER(1)                NOT NULL,
    sound_volume  NUMBER(3)                NOT NULL,
    tts_enabled   NUMBER(1)                NOT NULL,
    tts_volume    NUMBER(3)                NOT NULL,
    tts_rate      VARCHAR2(10)             NOT NULL,
    updated_at    TIMESTAMP DEFAULT SYSTIMESTAMP NOT NULL,
    CONSTRAINT pk_donation_alert_setting PRIMARY KEY (channel_id),
    CONSTRAINT fk_donation_alert_channel FOREIGN KEY (channel_id) REFERENCES channel (id),
    CONSTRAINT ck_donation_alert_sound_enabled CHECK (sound_enabled IN (0, 1)),
    CONSTRAINT ck_donation_alert_sound_volume CHECK (sound_volume BETWEEN 0 AND 100),
    CONSTRAINT ck_donation_alert_tts_enabled CHECK (tts_enabled IN (0, 1)),
    CONSTRAINT ck_donation_alert_tts_volume CHECK (tts_volume BETWEEN 0 AND 100),
    CONSTRAINT ck_donation_alert_tts_rate CHECK (tts_rate IN ('NORMAL', 'FAST', 'FASTER'))
);
