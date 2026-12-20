-- 이미 저장한 벡터는 기존 행사 프로필과 함께 보존한다.
ALTER TABLE chat_rooms ALTER COLUMN embedding_profile SET DEFAULT 'oai-te3l-1536-sym-v1';
