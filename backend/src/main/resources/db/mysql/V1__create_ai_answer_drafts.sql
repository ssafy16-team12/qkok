-- 호스트 AI 답변 초안(F1310). 핵심 데이터(PostgreSQL)와 트랜잭션으로 묶이지 않는 부가 기록이라 MySQL에 둔다.
-- event_id, group_id, host_user_id는 PostgreSQL 행을 가리키는 값이며 DB가 달라 외래키를 걸지 않는다.
CREATE TABLE ai_answer_drafts (
    id           BIGINT       NOT NULL AUTO_INCREMENT PRIMARY KEY,
    event_id     BIGINT       NOT NULL,
    group_id     BIGINT       NOT NULL,
    host_user_id BIGINT       NOT NULL,
    instruction  VARCHAR(300) NOT NULL,
    draft        TEXT         NOT NULL,
    model        VARCHAR(50)  NOT NULL,
    latency_ms   INT          NOT NULL,
    created_at   DATETIME(6)  NOT NULL,
    INDEX ix_ai_answer_drafts_group (group_id, created_at)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci;
