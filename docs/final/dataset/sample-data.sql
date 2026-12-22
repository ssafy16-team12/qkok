-- QKok | 08. 검증용 합성 데이터. 07-schema.sql을 적용한 빈 검증 DB에서 한 번만 실행한다.
-- 외부 통신, 로그인, 실물 쿠폰과 푸시 발송을 위한 값은 포함하지 않는다.
BEGIN;
SET LOCAL TIME ZONE 'Asia/Seoul';
SET LOCAL search_path = public, pg_catalog;

DO $$
BEGIN
    IF EXISTS (SELECT 1 FROM users) OR EXISTS (SELECT 1 FROM chat_rooms)
       OR to_regclass('public.flyway_schema_history') IS NOT NULL THEN
        RAISE EXCEPTION '빈 검증 DB에서만 실행하세요.';
    END IF;
END $$;

-- 새 identity가 1부터 시작하는 검증 DB를 전제로 한다.
INSERT INTO users(provider, provider_subject, nickname, created_at) VALUES
 ('google','sample-host','진행자','2026-12-21 09:00'),
 ('google','sample-a','가람','2026-12-21 09:01'),
 ('google','sample-b','나래','2026-12-21 09:02'),
 ('google','sample-c','다온','2026-12-21 09:03');
UPDATE users SET nickname='가람별' WHERE provider_subject='sample-a';

INSERT INTO chat_rooms(host_id,title,join_code,status,created_at,started_at)
VALUES (1,'기술 이야기','QK27AB89','LIVE','2026-12-21 09:30','2026-12-21 10:00');
INSERT INTO chat_room_participants(chat_room_id,user_id,joined_at)
SELECT 1,id,CASE WHEN id=1 THEN timestamptz '2026-12-21 09:30' ELSE timestamptz '2026-12-21 09:55' END FROM users;

INSERT INTO chat_messages(chat_room_id,chat_seq,user_id,content,client_msg_id,received_at,created_at)
SELECT 1,seq,author,body,'msg-'||seq,stamp,stamp+interval '100 milliseconds'
FROM (VALUES
 (1,1,'채팅으로 질문을 남겨 주세요.',timestamptz '2026-12-21 10:00:01'),
 (2,2,'프로젝트 소스 코드는 공개할 예정인가요?','2026-12-21 10:00:05'),
 (3,3,'깃허브에 코드를 공개하실 계획인지 궁금해요','2026-12-21 10:00:06'),
 (4,4,'응모합니다','2026-12-21 10:00:07'),
 (5,2,'오늘 발표 기대돼요','2026-12-21 10:00:08')
) AS m(seq,author,body,stamp);
INSERT INTO room_cursor(chat_room_id,last_stream_id,last_chat_seq,updated_at)
VALUES (1,'1797814808000-0',5,'2026-12-21 10:00:09');

INSERT INTO question_groups(chat_room_id,representative_text,asker_count,status,answer_started_at)
SELECT 1,content,2,'ANSWERING','2026-12-21 10:01' FROM chat_messages WHERE chat_seq=2;
-- 결과만 고정한다. 외부 모델의 벡터나 점수를 임의로 생성하지 않는다.
INSERT INTO questions(chat_room_id,chat_message_id,group_id,user_id,status,stage,source,joined_at,next_attempt_at)
SELECT 1,id,1,user_id,'AUTO','GROUPED',CASE chat_seq WHEN 2 THEN 'RULE' ELSE 'LLM' END,
       received_at+interval '3 seconds', received_at
FROM chat_messages WHERE chat_seq IN (2,3) ORDER BY chat_seq;
UPDATE question_groups SET representative_question_id=(SELECT id FROM questions WHERE user_id=2) WHERE id=1;

INSERT INTO giveaways(chat_room_id,type,prize_name,capacity,winner_count,status,cutoff_seq,cutoff_stream_id,created_at,ended_at)
VALUES (1,'RANDOM','연습용 음료권',1,1,'DRAWN',5,'1797814808000-0','2026-12-21 10:00','2026-12-21 10:02');
INSERT INTO giveaway_entries(giveaway_id,user_id,seq,entered_at)
VALUES (1,2,0,'2026-12-21 10:02'),(1,3,1,'2026-12-21 10:02'),(1,4,2,'2026-12-21 10:02');
INSERT INTO giveaway_winners(giveaway_id,user_id,win_rank,status,filled_at,claimed_at)
VALUES (1,2,1,'CLAIMED','2026-12-21 10:02:01','2026-12-21 10:03');
INSERT INTO coupons(giveaway_id,winner_id,code,image_key,status,created_at,assigned_at)
VALUES (1,1,repeat('0',64),'sample/no-object.png','ASSIGNED','2026-12-21 10:00:02','2026-12-21 10:02:01');

INSERT INTO notifications(user_id,event_id,type,ref_id,payload,push_status,created_at)
SELECT user_id,1,'ANSWER_STARTED',1,jsonb_build_object('eventId',1,'representativeText',g.representative_text),
       'SKIPPED',g.answer_started_at FROM questions q JOIN question_groups g ON q.group_id=g.id;
INSERT INTO notifications(user_id,event_id,type,ref_id,payload,push_status,created_at) VALUES
 (2,1,'WON',1,'{"eventId":1,"prizeName":"연습용 음료권","winnerId":1,"giveawayId":1,"winRank":1,"eventTitle":"기술 이야기"}','SKIPPED','2026-12-21 10:02:01'),
 (2,1,'COUPON_ASSIGNED',1,'{"eventId":1,"prizeName":"연습용 음료권","winnerId":1,"giveawayId":1}','SKIPPED','2026-12-21 10:02:01');

-- 실제 DB 트리거로 답변이 완료된다. 아래 익명화는 회원 탈퇴 이후의 DB 상태만 재현한다.
UPDATE chat_rooms SET status='ENDED',ended_at='2026-12-21 10:05',end_stream_id='1797814808000-0' WHERE id=1;
UPDATE users SET nickname='탈퇴한 사용자', provider_subject='withdrawn:'||id, deleted_at='2026-12-21 10:06' WHERE id=4;

DO $$
BEGIN
    IF NOT EXISTS (SELECT 1 FROM question_groups WHERE status='ANSWERED' AND answered_at='2026-12-21 10:05')
       OR (SELECT count(DISTINCT user_id) FROM questions) <> 2
       OR (SELECT count(*) FROM giveaway_entries) <> 3
       OR (SELECT count(*) FROM notifications) <> 4
       OR NOT EXISTS (SELECT 1 FROM chat_messages m JOIN users u ON u.id=m.user_id WHERE u.deleted_at IS NOT NULL)
       OR NOT EXISTS (SELECT 1 FROM coupons c JOIN giveaway_winners w ON c.winner_id=w.id WHERE w.status='CLAIMED') THEN
        RAISE EXCEPTION '예상 결과와 다릅니다.';
    END IF;
END $$;
COMMIT;
