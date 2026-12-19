CREATE TABLE answer_sessions (
    id         BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    group_id   BIGINT NOT NULL REFERENCES question_groups (id),
    started_at TIMESTAMPTZ NOT NULL DEFAULT clock_timestamp(),
    ended_at   TIMESTAMPTZ,
    CHECK (ended_at IS NULL OR ended_at >= started_at)
);
CREATE UNIQUE INDEX uk_answer_sessions_active ON answer_sessions (group_id) WHERE ended_at IS NULL;
CREATE INDEX idx_answer_sessions_group ON answer_sessions (group_id, id DESC);

-- 기존 알림은 발송 대기열에 다시 넣지 않는다.
ALTER TABLE notifications
    ADD COLUMN answer_session_id BIGINT REFERENCES answer_sessions (id),
    ADD COLUMN payload JSONB,
    ADD COLUMN due_at TIMESTAMPTZ,
    ADD COLUMN push_status VARCHAR(20) CHECK (push_status IN ('PENDING', 'SENT', 'FAILED', 'SKIPPED'));

CREATE UNIQUE INDEX uk_notifications_answer_session
    ON notifications (user_id, answer_session_id, type) WHERE answer_session_id IS NOT NULL;
