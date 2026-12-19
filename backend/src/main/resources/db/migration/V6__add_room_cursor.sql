-- Persister의 방별 저장 위치. 조건부 UPDATE로 펜싱해 같은 방을 두 Worker가 처리해도 한쪽만 커밋한다(SPEC 16.2).
-- 행은 Persister가 방을 처음 맡을 때 만든다.
CREATE TABLE room_cursor (
    chat_room_id   BIGINT      PRIMARY KEY REFERENCES chat_rooms (id),
    last_stream_id VARCHAR(40) NOT NULL DEFAULT '0-0',
    updated_at     TIMESTAMPTZ NOT NULL DEFAULT now()
);
