ALTER TABLE questions
    ADD COLUMN stage VARCHAR(20)
        CHECK (stage IN ('CANDIDATE', 'PENDING_EMBED', 'GROUPED', 'REJECTED', 'UNVERIFIED', 'FAILED')),
    ADD COLUMN claim_token UUID,
    ADD COLUMN lease_until TIMESTAMPTZ,
    ADD COLUMN content_version BIGINT NOT NULL DEFAULT 0 CHECK (content_version >= 0),
    ADD COLUMN attempts INTEGER NOT NULL DEFAULT 0 CHECK (attempts >= 0),
    ADD COLUMN next_attempt_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    ADD COLUMN last_error_code VARCHAR(40),
    ADD COLUMN retry_batch_limit INTEGER CHECK (retry_batch_limit > 0),
    ADD CONSTRAINT questions_classification_lease_pair
        CHECK ((claim_token IS NULL) = (lease_until IS NULL));

CREATE INDEX idx_questions_classification_stage
    ON questions (chat_room_id, stage, id)
    WHERE stage IN ('CANDIDATE', 'PENDING_EMBED');
