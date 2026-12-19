-- 동시에 진행할 수 있는 답변은 행사마다 한 건이다.
CREATE UNIQUE INDEX uk_question_groups_answering_room
    ON question_groups (chat_room_id) WHERE status = 'ANSWERING';

-- 행사 상태 변경과 마지막 답변 완료는 함께 커밋하거나 함께 롤백한다.
CREATE FUNCTION finish_answer_on_room_end() RETURNS trigger
LANGUAGE plpgsql AS $$
BEGIN
    UPDATE question_groups
       SET status = 'ANSWERED',
           answered_at = GREATEST(answer_started_at, COALESCE(NEW.ended_at, clock_timestamp()))
     WHERE chat_room_id = NEW.id AND status = 'ANSWERING';
    RETURN NEW;
END;
$$;

CREATE TRIGGER finish_answer_on_room_end
    AFTER UPDATE OF status ON chat_rooms
    FOR EACH ROW WHEN (OLD.status <> 'ENDED' AND NEW.status = 'ENDED')
    EXECUTE FUNCTION finish_answer_on_room_end();
