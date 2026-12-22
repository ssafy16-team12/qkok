-- 참여 이력(GET /api/me/events)을 사용자별 최근 입장 순으로 읽는다. 기존 기본 키는 (chat_room_id, user_id) 순이라 사용자 기준 조회에 쓰이지 않는다.
CREATE INDEX idx_chat_room_participants_user ON chat_room_participants (user_id, joined_at DESC, chat_room_id DESC);
