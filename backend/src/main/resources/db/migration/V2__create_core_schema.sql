CREATE TABLE users (
    id               BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    provider         VARCHAR(20)  NOT NULL CHECK (provider = 'google'),
    provider_subject VARCHAR(255) NOT NULL,
    nickname         VARCHAR(50)  NOT NULL,
    created_at       TIMESTAMPTZ  NOT NULL DEFAULT now(),
    UNIQUE (provider, provider_subject)
);

CREATE TABLE chat_rooms (
    id         BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    host_id    BIGINT       NOT NULL REFERENCES users (id),
    title      VARCHAR(200) NOT NULL,
    join_code  VARCHAR(20)  NOT NULL UNIQUE,
    status     VARCHAR(20)  NOT NULL DEFAULT 'SCHEDULED'
               CHECK (status IN ('SCHEDULED', 'LIVE', 'ENDED')),
    started_at TIMESTAMPTZ,
    ended_at   TIMESTAMPTZ,
    created_at TIMESTAMPTZ  NOT NULL DEFAULT now()
);

CREATE TABLE chat_room_participants (
    chat_room_id BIGINT      NOT NULL REFERENCES chat_rooms (id),
    user_id      BIGINT      NOT NULL REFERENCES users (id),
    joined_at    TIMESTAMPTZ NOT NULL DEFAULT now(),
    PRIMARY KEY (chat_room_id, user_id)
);

CREATE TABLE chat_messages (
    id            BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    chat_room_id  BIGINT       NOT NULL REFERENCES chat_rooms (id),
    chat_seq      BIGINT       NOT NULL CHECK (chat_seq >= 1),
    user_id       BIGINT       NOT NULL REFERENCES users (id),
    content       VARCHAR(500) NOT NULL CHECK (char_length(content) >= 1),
    client_msg_id VARCHAR(64)  NOT NULL,
    received_at   TIMESTAMPTZ  NOT NULL,
    deleted_at    TIMESTAMPTZ,
    created_at    TIMESTAMPTZ  NOT NULL DEFAULT now(),
    UNIQUE (chat_room_id, chat_seq),
    UNIQUE (chat_room_id, user_id, client_msg_id)
);

CREATE TABLE question_groups (
    id                  BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    chat_room_id        BIGINT       NOT NULL REFERENCES chat_rooms (id),
    representative_text VARCHAR(500) NOT NULL,
    asker_count         INT          NOT NULL DEFAULT 0 CHECK (asker_count >= 0),
    status              VARCHAR(20)  NOT NULL DEFAULT 'OPEN'
                        CHECK (status IN ('OPEN', 'ANSWERING', 'ANSWERED', 'EXCLUDED')),
    answer_started_at   TIMESTAMPTZ,
    answered_at         TIMESTAMPTZ
);
CREATE INDEX idx_question_groups_room ON question_groups (chat_room_id, status);

CREATE TABLE questions (
    id              BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    chat_room_id    BIGINT      NOT NULL REFERENCES chat_rooms (id),
    chat_message_id BIGINT      NOT NULL UNIQUE REFERENCES chat_messages (id),
    group_id        BIGINT      REFERENCES question_groups (id),
    user_id         BIGINT      NOT NULL REFERENCES users (id),
    status          VARCHAR(20) NOT NULL CHECK (status IN ('AUTO', 'HOST_EDITED', 'EXCLUDED')),
    confidence      REAL        CHECK (confidence IS NULL OR confidence BETWEEN 0 AND 1)
);
CREATE INDEX idx_questions_room ON questions (chat_room_id);
CREATE INDEX idx_questions_group ON questions (group_id, user_id);
CREATE INDEX idx_questions_user ON questions (user_id, chat_room_id);

CREATE TABLE giveaways (
    id                 BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    chat_room_id       BIGINT       NOT NULL REFERENCES chat_rooms (id),
    type               VARCHAR(20)  NOT NULL CHECK (type IN ('FIRST_COME', 'RANDOM')),
    prize_name         VARCHAR(100) NOT NULL,
    capacity           INT          NOT NULL CHECK (capacity > 0),
    winner_count       INT          NOT NULL DEFAULT 0,
    opens_at           TIMESTAMPTZ,
    status             VARCHAR(20)  NOT NULL
                       CHECK (status IN ('SCHEDULED', 'OPEN', 'CLOSED', 'DRAWN', 'CANCELLED')),
    cutoff_seq         BIGINT,
    ended_at           TIMESTAMPTZ,
    created_at         TIMESTAMPTZ  NOT NULL DEFAULT now(),
    CHECK (winner_count BETWEEN 0 AND capacity),
    CHECK (type = 'FIRST_COME' OR opens_at IS NULL),
    CHECK (type = 'RANDOM' OR cutoff_seq IS NULL),
    CHECK (type <> 'FIRST_COME' OR status <> 'SCHEDULED' OR opens_at IS NULL),
    CHECK (type <> 'FIRST_COME' OR status IN ('SCHEDULED', 'CANCELLED') OR opens_at IS NOT NULL)
);
CREATE UNIQUE INDEX uk_giveaways_one_active_first_come
    ON giveaways (chat_room_id) WHERE type = 'FIRST_COME' AND status IN ('SCHEDULED', 'OPEN');
CREATE INDEX idx_giveaways_room ON giveaways (chat_room_id, status);

CREATE TABLE giveaway_entries (
    giveaway_id BIGINT      NOT NULL REFERENCES giveaways (id),
    user_id     BIGINT      NOT NULL REFERENCES users (id),
    seq         INT         NOT NULL CHECK (seq >= 0),
    entered_at  TIMESTAMPTZ NOT NULL DEFAULT now(),
    PRIMARY KEY (giveaway_id, user_id),
    UNIQUE (giveaway_id, seq)
);

CREATE TABLE giveaway_winners (
    id          BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    giveaway_id BIGINT      NOT NULL REFERENCES giveaways (id),
    user_id     BIGINT      NOT NULL REFERENCES users (id),
    win_rank    INT         NOT NULL CHECK (win_rank >= 1),
    status      VARCHAR(20) NOT NULL
                CHECK (status IN ('COUPON_PENDING', 'ASSIGNED', 'CLAIMED')),
    filled_at   TIMESTAMPTZ NOT NULL DEFAULT now(),
    claimed_at  TIMESTAMPTZ,
    UNIQUE (giveaway_id, win_rank),
    UNIQUE (giveaway_id, user_id),
    UNIQUE (id, giveaway_id),
    CHECK ((status = 'CLAIMED') = (claimed_at IS NOT NULL))
);
CREATE INDEX idx_giveaway_winners_user ON giveaway_winners (user_id);

CREATE TABLE coupons (
    id          BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    giveaway_id BIGINT       NOT NULL REFERENCES giveaways (id),
    winner_id   BIGINT       UNIQUE,
    code        CHAR(64)     NOT NULL UNIQUE,
    image_key   VARCHAR(255),
    status      VARCHAR(20)  NOT NULL DEFAULT 'AVAILABLE'
                CHECK (status IN ('AVAILABLE', 'ASSIGNED', 'VOID')),
    assigned_at TIMESTAMPTZ,
    created_at  TIMESTAMPTZ  NOT NULL DEFAULT now(),
    expires_at  TIMESTAMPTZ,
    CHECK ((status = 'AVAILABLE' AND winner_id IS NULL AND assigned_at IS NULL)
        OR (status = 'ASSIGNED' AND winner_id IS NOT NULL AND assigned_at IS NOT NULL)
        OR (status = 'VOID' AND winner_id IS NULL)),
    CHECK (status <> 'AVAILABLE' OR image_key IS NOT NULL),
    FOREIGN KEY (winner_id, giveaway_id) REFERENCES giveaway_winners (id, giveaway_id)
);
CREATE INDEX idx_coupons_pick ON coupons (giveaway_id, status, id);

CREATE TABLE notifications (
    id         BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    user_id    BIGINT      NOT NULL REFERENCES users (id),
    event_id   BIGINT      NOT NULL REFERENCES chat_rooms (id),
    type       VARCHAR(20) NOT NULL CHECK (type IN ('ANSWER_STARTED', 'WON', 'COUPON_ASSIGNED')),
    ref_id     BIGINT      NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    read_at    TIMESTAMPTZ
);
CREATE UNIQUE INDEX uk_notifications_ref
    ON notifications (user_id, type, ref_id) WHERE type IN ('WON', 'COUPON_ASSIGNED');
CREATE INDEX idx_notifications_user ON notifications (user_id, created_at DESC);
CREATE INDEX idx_notifications_event ON notifications (event_id);
