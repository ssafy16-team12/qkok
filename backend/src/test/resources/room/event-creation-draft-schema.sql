-- ROOM-01 저장 테스트용 V2 초안입니다. 실제 Flyway 마이그레이션은 COMMON-31에서 제공합니다.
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
