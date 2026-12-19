-- Persister의 방별 저장 위치. 조건부 UPDATE로 펜싱해 같은 방을 두 Worker가 처리해도 한쪽만 커밋한다(SPEC 16.2).
-- 행은 Persister가 방을 처음 맡을 때 만든다.
-- last_chat_seq는 처리를 마친 마지막 채팅 순번이다. 재전송이라 저장을 건너뛴 순번도 포함하므로,
-- 질문 분류기는 행이 없어도 이 값으로 처리 완료 여부를 판단한다.
CREATE TABLE room_cursor (
    chat_room_id   BIGINT      PRIMARY KEY REFERENCES chat_rooms (id),
    last_stream_id VARCHAR(40) NOT NULL DEFAULT '0-0',
    last_chat_seq  BIGINT      NOT NULL DEFAULT 0 CHECK (last_chat_seq >= 0),
    updated_at     TIMESTAMPTZ NOT NULL DEFAULT now()
);
