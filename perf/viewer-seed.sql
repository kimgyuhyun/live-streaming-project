DECLARE
    occupied NUMBER;
    member_id NUMBER;
    channel_id NUMBER;
BEGIN
    SELECT (SELECT COUNT(*) FROM member) + (SELECT COUNT(*) FROM channel) + (SELECT COUNT(*) FROM broadcast)
      INTO occupied FROM dual;
    IF occupied <> 0 THEN
        RAISE_APPLICATION_ERROR(-20042, 'The isolated viewer database must be empty before seeding');
    END IF;

    FOR i IN 1..1000 LOOP
        INSERT INTO member (email, password_hash, nickname, role)
        VALUES ('viewer42-' || i || '@example.invalid', 'unused-synthetic-hash', 'viewer42' || i, 'STREAMER')
        RETURNING id INTO member_id;

        INSERT INTO channel (member_id, name, title) VALUES (member_id, 'viewer42-' || i, 'viewer42-' || i)
        RETURNING id INTO channel_id;

        INSERT INTO broadcast (channel_id) VALUES (channel_id);
    END LOOP;
END;
/
COMMIT;
SELECT TO_CHAR(id, 'FM99999999999999999990') FROM channel ORDER BY id;
EXIT SUCCESS
