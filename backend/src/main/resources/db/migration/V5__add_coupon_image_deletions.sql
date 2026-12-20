-- 지워야 할 쿠폰 이미지 S3 키. 쿠폰 행을 지우거나 이미지를 비운 뒤에도 객체 삭제를 재시도할 수 있게 키를 보존한다.
-- 업로드 전에 미리 넣은 키는 next_attempt_at을 늦춰 업로드·등록이 끝날 시간을 둔다.
CREATE TABLE coupon_image_deletions (
    image_key       VARCHAR(255) PRIMARY KEY,
    attempts        INT          NOT NULL DEFAULT 0 CHECK (attempts >= 0),
    next_attempt_at TIMESTAMPTZ  NOT NULL DEFAULT now(),
    created_at      TIMESTAMPTZ  NOT NULL DEFAULT now()
);
CREATE INDEX idx_coupon_image_deletions_due ON coupon_image_deletions (next_attempt_at);
