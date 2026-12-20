-- Web Push 발송 Worker의 선점 정보와 브라우저 구독(SPEC 6.5, 16.9)
ALTER TABLE notifications
    ADD COLUMN push_attempts    INT NOT NULL DEFAULT 0,
    ADD COLUMN push_claim_token UUID,
    ADD COLUMN push_lease_until TIMESTAMPTZ;

CREATE INDEX idx_notifications_push_due ON notifications (due_at) WHERE push_status = 'PENDING';

CREATE TABLE push_subscriptions (
    id              BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    user_id         BIGINT        NOT NULL REFERENCES users (id),
    endpoint        VARCHAR(2048) NOT NULL UNIQUE,
    p256dh          VARCHAR(128)  NOT NULL,
    auth            VARCHAR(64)   NOT NULL,
    created_at      TIMESTAMPTZ   NOT NULL DEFAULT now(),
    last_success_at TIMESTAMPTZ
);
CREATE INDEX idx_push_subscriptions_user ON push_subscriptions (user_id);
