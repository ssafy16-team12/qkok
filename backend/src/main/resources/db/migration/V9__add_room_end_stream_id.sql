-- CHAT-10에서 채팅 저장·분류·전파가 종료 경계에 도달했는지 판단한다.
ALTER TABLE chat_rooms ADD COLUMN end_stream_id VARCHAR(40);
