-- 랜덤 마감 순간의 Redis Stream 위치(PRIZE-08). 추첨 Worker는 room_cursor.last_stream_id가 이 위치에
-- 도달한 뒤에만 추첨한다(PRIZE-11). 마감 전에는 NULL이다.
-- V10·V11은 쓰지 않는다(먼저 병합된 V12·V13 뒤로 번호를 다시 매김, SPEC 6장).
ALTER TABLE giveaways ADD COLUMN cutoff_stream_id VARCHAR(40);
ALTER TABLE giveaways ADD CONSTRAINT ck_giveaways_cutoff_stream_random
    CHECK (type = 'RANDOM' OR cutoff_stream_id IS NULL);

-- 선착순 시작 순간의 채팅 순번(PRIZE-02). Redis 시각과 함께 원자적으로 읽어, 시작 시각과 같은 마이크로초에
-- 접수된 채팅도 실제 접수 순서(순번)로 시작 전후를 구분한다(SPEC 16.3). 선착순이 아니면 NULL이다.
ALTER TABLE giveaways ADD COLUMN opens_seq BIGINT;
ALTER TABLE giveaways ADD CONSTRAINT ck_giveaways_opens_seq_first_come
    CHECK (type = 'FIRST_COME' OR opens_seq IS NULL);
