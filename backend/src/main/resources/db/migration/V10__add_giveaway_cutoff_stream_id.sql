-- 랜덤 마감 순간의 Redis Stream 위치(PRIZE-08). 추첨 Worker는 room_cursor.last_stream_id가 이 위치에
-- 도달한 뒤에만 추첨한다(PRIZE-11). 마감 전에는 NULL이다.
-- V7·V8(QA-99)과 V9(ROOM-101)는 다른 작업이 사용한다.
ALTER TABLE giveaways ADD COLUMN cutoff_stream_id VARCHAR(40);
ALTER TABLE giveaways ADD CONSTRAINT ck_giveaways_cutoff_stream_random
    CHECK (type = 'RANDOM' OR cutoff_stream_id IS NULL);
