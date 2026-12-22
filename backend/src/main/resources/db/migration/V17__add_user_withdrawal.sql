-- 회원 탈퇴(AUTH-185). 행사·당첨 기록은 현황판 보존(SPEC 18장) 때문에 남기고 사용자 행은 익명화한 뒤 표시만 한다.
ALTER TABLE users ADD COLUMN deleted_at TIMESTAMPTZ;
