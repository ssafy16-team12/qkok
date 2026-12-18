ALTER TABLE chat_rooms
    ADD COLUMN embedding_profile VARCHAR(50) NOT NULL DEFAULT 'oai-te3s-1536-sym-v1';

ALTER TABLE questions
    ADD COLUMN source VARCHAR(10) CHECK (source IN ('RULE', 'LLM')),
    ADD COLUMN embedding VECTOR(1536),
    ADD COLUMN embedding_profile VARCHAR(50),
    ADD COLUMN embedding_version BIGINT,
    ADD COLUMN match_similarity DOUBLE PRECISION,
    ADD COLUMN joined_at TIMESTAMPTZ,
    ADD CONSTRAINT questions_embedding_metadata
        CHECK ((embedding IS NULL) = (embedding_profile IS NULL)
           AND (embedding IS NULL) = (embedding_version IS NULL));

ALTER TABLE question_groups
    ADD COLUMN representative_question_id BIGINT REFERENCES questions (id);
