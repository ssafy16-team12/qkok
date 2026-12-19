-- 기존 알림은 발송 대기열에 다시 넣지 않는다.
ALTER TABLE notifications
    ADD COLUMN payload JSONB,
    ADD COLUMN due_at TIMESTAMPTZ,
    ADD COLUMN push_status VARCHAR(20) CHECK (push_status IN ('PENDING', 'SENT', 'FAILED', 'SKIPPED'));

CREATE UNIQUE INDEX uk_notifications_answer_started
    ON notifications (user_id, type, ref_id) WHERE type = 'ANSWER_STARTED';
