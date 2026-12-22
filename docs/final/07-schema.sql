-- QKok | 07. DB 스키마 | PostgreSQL 16 + pgvector
-- 빈 검증 DB 전용. 기존 앱 DB에서는 Flyway를 사용한다.
-- develop 0cba7e5에서 V17까지 적용한 구조. 소유자, 권한, 데이터, Flyway 이력 제외.
-- psql -X -v ON_ERROR_STOP=1 -d qkok_review -f 07-schema.sql
BEGIN;
SET LOCAL search_path = pg_catalog;
CREATE EXTENSION IF NOT EXISTS vector WITH SCHEMA public;

COMMENT ON EXTENSION vector IS 'vector data type and ivfflat and hnsw access methods';

CREATE FUNCTION public.finish_answer_on_room_end() RETURNS trigger
    LANGUAGE plpgsql
    AS $$
BEGIN
    UPDATE question_groups
       SET status = 'ANSWERED',
           answered_at = GREATEST(answer_started_at, COALESCE(NEW.ended_at, clock_timestamp()))
     WHERE chat_room_id = NEW.id AND status = 'ANSWERING';
    RETURN NEW;
END;
$$;

CREATE TABLE public.chat_messages (
    id bigint NOT NULL,
    chat_room_id bigint NOT NULL,
    chat_seq bigint NOT NULL,
    user_id bigint NOT NULL,
    content character varying(500) NOT NULL,
    client_msg_id character varying(64) NOT NULL,
    received_at timestamp with time zone NOT NULL,
    deleted_at timestamp with time zone,
    created_at timestamp with time zone DEFAULT now() NOT NULL,
    CONSTRAINT chat_messages_chat_seq_check CHECK ((chat_seq >= 1)),
    CONSTRAINT chat_messages_content_check CHECK ((char_length((content)::text) >= 1))
);

ALTER TABLE public.chat_messages ALTER COLUMN id ADD GENERATED ALWAYS AS IDENTITY (
    SEQUENCE NAME public.chat_messages_id_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1
);

CREATE TABLE public.chat_room_participants (
    chat_room_id bigint NOT NULL,
    user_id bigint NOT NULL,
    joined_at timestamp with time zone DEFAULT now() NOT NULL
);

CREATE TABLE public.chat_rooms (
    id bigint NOT NULL,
    host_id bigint NOT NULL,
    title character varying(200) NOT NULL,
    join_code character varying(20) NOT NULL,
    status character varying(20) DEFAULT 'SCHEDULED'::character varying NOT NULL,
    started_at timestamp with time zone,
    ended_at timestamp with time zone,
    created_at timestamp with time zone DEFAULT now() NOT NULL,
    embedding_profile character varying(50) DEFAULT 'oai-te3l-1536-sym-v1'::character varying NOT NULL,
    end_stream_id character varying(40),
    CONSTRAINT chat_rooms_status_check CHECK ((status IN ('SCHEDULED', 'LIVE', 'ENDED')))
);

ALTER TABLE public.chat_rooms ALTER COLUMN id ADD GENERATED ALWAYS AS IDENTITY (
    SEQUENCE NAME public.chat_rooms_id_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1
);

CREATE TABLE public.coupon_image_deletions (
    image_key character varying(255) NOT NULL,
    attempts integer DEFAULT 0 NOT NULL,
    next_attempt_at timestamp with time zone DEFAULT now() NOT NULL,
    created_at timestamp with time zone DEFAULT now() NOT NULL,
    CONSTRAINT coupon_image_deletions_attempts_check CHECK ((attempts >= 0))
);

CREATE TABLE public.coupons (
    id bigint NOT NULL,
    giveaway_id bigint NOT NULL,
    winner_id bigint,
    code character(64) NOT NULL,
    image_key character varying(255),
    status character varying(20) DEFAULT 'AVAILABLE'::character varying NOT NULL,
    assigned_at timestamp with time zone,
    created_at timestamp with time zone DEFAULT now() NOT NULL,
    expires_at timestamp with time zone,
    CONSTRAINT coupons_check CHECK (((((status)::text = 'AVAILABLE'::text) AND (winner_id IS NULL) AND (assigned_at IS NULL)) OR (((status)::text = 'ASSIGNED'::text) AND (winner_id IS NOT NULL) AND (assigned_at IS NOT NULL)) OR (((status)::text = 'VOID'::text) AND (winner_id IS NULL)))),
    CONSTRAINT coupons_check1 CHECK ((((status)::text <> 'AVAILABLE'::text) OR (image_key IS NOT NULL))),
    CONSTRAINT coupons_status_check CHECK ((status IN ('AVAILABLE', 'ASSIGNED', 'VOID')))
);

ALTER TABLE public.coupons ALTER COLUMN id ADD GENERATED ALWAYS AS IDENTITY (
    SEQUENCE NAME public.coupons_id_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1
);

CREATE TABLE public.giveaway_entries (
    giveaway_id bigint NOT NULL,
    user_id bigint NOT NULL,
    seq integer NOT NULL,
    entered_at timestamp with time zone DEFAULT now() NOT NULL,
    CONSTRAINT giveaway_entries_seq_check CHECK ((seq >= 0))
);

CREATE TABLE public.giveaway_winners (
    id bigint NOT NULL,
    giveaway_id bigint NOT NULL,
    user_id bigint NOT NULL,
    win_rank integer NOT NULL,
    status character varying(20) NOT NULL,
    filled_at timestamp with time zone DEFAULT now() NOT NULL,
    claimed_at timestamp with time zone,
    CONSTRAINT giveaway_winners_check CHECK ((((status)::text = 'CLAIMED'::text) = (claimed_at IS NOT NULL))),
    CONSTRAINT giveaway_winners_status_check CHECK ((status IN ('COUPON_PENDING', 'ASSIGNED', 'CLAIMED'))),
    CONSTRAINT giveaway_winners_win_rank_check CHECK ((win_rank >= 1))
);

ALTER TABLE public.giveaway_winners ALTER COLUMN id ADD GENERATED ALWAYS AS IDENTITY (
    SEQUENCE NAME public.giveaway_winners_id_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1
);

CREATE TABLE public.giveaways (
    id bigint NOT NULL,
    chat_room_id bigint NOT NULL,
    type character varying(20) NOT NULL,
    prize_name character varying(100) NOT NULL,
    capacity integer NOT NULL,
    winner_count integer DEFAULT 0 NOT NULL,
    opens_at timestamp with time zone,
    status character varying(20) NOT NULL,
    cutoff_seq bigint,
    ended_at timestamp with time zone,
    created_at timestamp with time zone DEFAULT now() NOT NULL,
    cutoff_stream_id character varying(40),
    opens_seq bigint,
    replaces_giveaway_id bigint,
    lineage_id bigint,
    CONSTRAINT ck_giveaways_cutoff_stream_random CHECK ((((type)::text = 'RANDOM'::text) OR (cutoff_stream_id IS NULL))),
    CONSTRAINT ck_giveaways_opens_seq_first_come CHECK ((((type)::text = 'FIRST_COME'::text) OR (opens_seq IS NULL))),
    CONSTRAINT ck_giveaways_replacement_lineage CHECK (((replaces_giveaway_id IS NULL) = (lineage_id IS NULL))),
    CONSTRAINT giveaways_capacity_check CHECK ((capacity > 0)),
    CONSTRAINT giveaways_check CHECK (((winner_count >= 0) AND (winner_count <= capacity))),
    CONSTRAINT giveaways_check1 CHECK ((((type)::text = 'FIRST_COME'::text) OR (opens_at IS NULL))),
    CONSTRAINT giveaways_check2 CHECK ((((type)::text = 'RANDOM'::text) OR (cutoff_seq IS NULL))),
    CONSTRAINT giveaways_check3 CHECK ((((type)::text <> 'FIRST_COME'::text) OR ((status)::text <> 'SCHEDULED'::text) OR (opens_at IS NULL))),
    CONSTRAINT giveaways_check4 CHECK ((((type)::text <> 'FIRST_COME'::text) OR (status IN ('SCHEDULED', 'CANCELLED')) OR (opens_at IS NOT NULL))),
    CONSTRAINT giveaways_status_check CHECK ((status IN ('SCHEDULED', 'OPEN', 'CLOSED', 'DRAWN', 'CANCELLED'))),
    CONSTRAINT giveaways_type_check CHECK ((type IN ('FIRST_COME', 'RANDOM')))
);

ALTER TABLE public.giveaways ALTER COLUMN id ADD GENERATED ALWAYS AS IDENTITY (
    SEQUENCE NAME public.giveaways_id_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1
);

CREATE TABLE public.notifications (
    id bigint NOT NULL,
    user_id bigint NOT NULL,
    event_id bigint NOT NULL,
    type character varying(20) NOT NULL,
    ref_id bigint NOT NULL,
    created_at timestamp with time zone DEFAULT now() NOT NULL,
    read_at timestamp with time zone,
    payload jsonb,
    due_at timestamp with time zone,
    push_status character varying(20),
    push_attempts integer DEFAULT 0 NOT NULL,
    push_claim_token uuid,
    push_lease_until timestamp with time zone,
    CONSTRAINT notifications_push_status_check CHECK ((push_status IN ('PENDING', 'SENT', 'FAILED', 'SKIPPED'))),
    CONSTRAINT notifications_type_check CHECK ((type IN ('ANSWER_STARTED', 'WON', 'COUPON_ASSIGNED')))
);

ALTER TABLE public.notifications ALTER COLUMN id ADD GENERATED ALWAYS AS IDENTITY (
    SEQUENCE NAME public.notifications_id_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1
);

CREATE TABLE public.push_subscriptions (
    id bigint NOT NULL,
    user_id bigint NOT NULL,
    endpoint character varying(2048) NOT NULL,
    p256dh character varying(128) NOT NULL,
    auth character varying(64) NOT NULL,
    created_at timestamp with time zone DEFAULT now() NOT NULL,
    last_success_at timestamp with time zone
);

ALTER TABLE public.push_subscriptions ALTER COLUMN id ADD GENERATED ALWAYS AS IDENTITY (
    SEQUENCE NAME public.push_subscriptions_id_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1
);

CREATE TABLE public.question_groups (
    id bigint NOT NULL,
    chat_room_id bigint NOT NULL,
    representative_text character varying(500) NOT NULL,
    asker_count integer DEFAULT 0 NOT NULL,
    status character varying(20) DEFAULT 'OPEN'::character varying NOT NULL,
    answer_started_at timestamp with time zone,
    answered_at timestamp with time zone,
    representative_question_id bigint,
    CONSTRAINT question_groups_asker_count_check CHECK ((asker_count >= 0)),
    CONSTRAINT question_groups_status_check CHECK ((status IN ('OPEN', 'ANSWERING', 'ANSWERED', 'EXCLUDED')))
);

ALTER TABLE public.question_groups ALTER COLUMN id ADD GENERATED ALWAYS AS IDENTITY (
    SEQUENCE NAME public.question_groups_id_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1
);

CREATE TABLE public.questions (
    id bigint NOT NULL,
    chat_room_id bigint NOT NULL,
    chat_message_id bigint NOT NULL,
    group_id bigint,
    user_id bigint NOT NULL,
    status character varying(20) NOT NULL,
    confidence real,
    stage character varying(20),
    claim_token uuid,
    lease_until timestamp with time zone,
    content_version bigint DEFAULT 0 NOT NULL,
    attempts integer DEFAULT 0 NOT NULL,
    next_attempt_at timestamp with time zone DEFAULT CURRENT_TIMESTAMP NOT NULL,
    last_error_code character varying(40),
    retry_batch_limit integer,
    source character varying(10),
    embedding public.vector(1536),
    embedding_profile character varying(50),
    embedding_version bigint,
    match_similarity double precision,
    joined_at timestamp with time zone,
    CONSTRAINT questions_attempts_check CHECK ((attempts >= 0)),
    CONSTRAINT questions_classification_lease_pair CHECK (((claim_token IS NULL) = (lease_until IS NULL))),
    CONSTRAINT questions_confidence_check CHECK (((confidence IS NULL) OR ((confidence >= (0)::double precision) AND (confidence <= (1)::double precision)))),
    CONSTRAINT questions_content_version_check CHECK ((content_version >= 0)),
    CONSTRAINT questions_embedding_metadata CHECK ((((embedding IS NULL) = (embedding_profile IS NULL)) AND ((embedding IS NULL) = (embedding_version IS NULL)))),
    CONSTRAINT questions_retry_batch_limit_check CHECK ((retry_batch_limit > 0)),
    CONSTRAINT questions_source_check CHECK ((source IN ('RULE', 'LLM'))),
    CONSTRAINT questions_stage_check CHECK ((stage IN ('CANDIDATE', 'PENDING_EMBED', 'GROUPED', 'REJECTED', 'UNVERIFIED', 'FAILED'))),
    CONSTRAINT questions_status_check CHECK ((status IN ('AUTO', 'HOST_EDITED', 'EXCLUDED')))
);

ALTER TABLE public.questions ALTER COLUMN id ADD GENERATED ALWAYS AS IDENTITY (
    SEQUENCE NAME public.questions_id_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1
);

CREATE TABLE public.room_cursor (
    chat_room_id bigint NOT NULL,
    last_stream_id character varying(40) DEFAULT '0-0'::character varying NOT NULL,
    last_chat_seq bigint DEFAULT 0 NOT NULL,
    updated_at timestamp with time zone DEFAULT now() NOT NULL,
    CONSTRAINT room_cursor_last_chat_seq_check CHECK ((last_chat_seq >= 0))
);

CREATE TABLE public.users (
    id bigint NOT NULL,
    provider character varying(20) NOT NULL,
    provider_subject character varying(255) NOT NULL,
    nickname character varying(50) NOT NULL,
    created_at timestamp with time zone DEFAULT now() NOT NULL,
    deleted_at timestamp with time zone,
    CONSTRAINT users_provider_check CHECK (((provider)::text = 'google'::text))
);

ALTER TABLE public.users ALTER COLUMN id ADD GENERATED ALWAYS AS IDENTITY (
    SEQUENCE NAME public.users_id_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1
);

ALTER TABLE ONLY public.chat_messages
    ADD CONSTRAINT chat_messages_chat_room_id_chat_seq_key UNIQUE (chat_room_id, chat_seq);

ALTER TABLE ONLY public.chat_messages
    ADD CONSTRAINT chat_messages_chat_room_id_user_id_client_msg_id_key UNIQUE (chat_room_id, user_id, client_msg_id);

ALTER TABLE ONLY public.chat_messages
    ADD CONSTRAINT chat_messages_pkey PRIMARY KEY (id);

ALTER TABLE ONLY public.chat_room_participants
    ADD CONSTRAINT chat_room_participants_pkey PRIMARY KEY (chat_room_id, user_id);

ALTER TABLE ONLY public.chat_rooms
    ADD CONSTRAINT chat_rooms_join_code_key UNIQUE (join_code);

ALTER TABLE ONLY public.chat_rooms
    ADD CONSTRAINT chat_rooms_pkey PRIMARY KEY (id);

ALTER TABLE ONLY public.coupon_image_deletions
    ADD CONSTRAINT coupon_image_deletions_pkey PRIMARY KEY (image_key);

ALTER TABLE ONLY public.coupons
    ADD CONSTRAINT coupons_code_key UNIQUE (code);

ALTER TABLE ONLY public.coupons
    ADD CONSTRAINT coupons_pkey PRIMARY KEY (id);

ALTER TABLE ONLY public.coupons
    ADD CONSTRAINT coupons_winner_id_key UNIQUE (winner_id);

ALTER TABLE ONLY public.giveaway_entries
    ADD CONSTRAINT giveaway_entries_giveaway_id_seq_key UNIQUE (giveaway_id, seq);

ALTER TABLE ONLY public.giveaway_entries
    ADD CONSTRAINT giveaway_entries_pkey PRIMARY KEY (giveaway_id, user_id);

ALTER TABLE ONLY public.giveaway_winners
    ADD CONSTRAINT giveaway_winners_giveaway_id_user_id_key UNIQUE (giveaway_id, user_id);

ALTER TABLE ONLY public.giveaway_winners
    ADD CONSTRAINT giveaway_winners_giveaway_id_win_rank_key UNIQUE (giveaway_id, win_rank);

ALTER TABLE ONLY public.giveaway_winners
    ADD CONSTRAINT giveaway_winners_id_giveaway_id_key UNIQUE (id, giveaway_id);

ALTER TABLE ONLY public.giveaway_winners
    ADD CONSTRAINT giveaway_winners_pkey PRIMARY KEY (id);

ALTER TABLE ONLY public.giveaways
    ADD CONSTRAINT giveaways_pkey PRIMARY KEY (id);

ALTER TABLE ONLY public.giveaways
    ADD CONSTRAINT giveaways_replaces_giveaway_id_key UNIQUE (replaces_giveaway_id);

ALTER TABLE ONLY public.notifications
    ADD CONSTRAINT notifications_pkey PRIMARY KEY (id);

ALTER TABLE ONLY public.push_subscriptions
    ADD CONSTRAINT push_subscriptions_endpoint_key UNIQUE (endpoint);

ALTER TABLE ONLY public.push_subscriptions
    ADD CONSTRAINT push_subscriptions_pkey PRIMARY KEY (id);

ALTER TABLE ONLY public.question_groups
    ADD CONSTRAINT question_groups_pkey PRIMARY KEY (id);

ALTER TABLE ONLY public.questions
    ADD CONSTRAINT questions_chat_message_id_key UNIQUE (chat_message_id);

ALTER TABLE ONLY public.questions
    ADD CONSTRAINT questions_pkey PRIMARY KEY (id);

ALTER TABLE ONLY public.room_cursor
    ADD CONSTRAINT room_cursor_pkey PRIMARY KEY (chat_room_id);

ALTER TABLE ONLY public.users
    ADD CONSTRAINT users_pkey PRIMARY KEY (id);

ALTER TABLE ONLY public.users
    ADD CONSTRAINT users_provider_provider_subject_key UNIQUE (provider, provider_subject);

CREATE INDEX idx_chat_room_participants_user ON public.chat_room_participants USING btree (user_id, joined_at DESC, chat_room_id DESC);

CREATE INDEX idx_coupon_image_deletions_due ON public.coupon_image_deletions USING btree (next_attempt_at);

CREATE INDEX idx_coupons_pick ON public.coupons USING btree (giveaway_id, status, id);

CREATE INDEX idx_giveaway_winners_user ON public.giveaway_winners USING btree (user_id);

CREATE INDEX idx_giveaways_room ON public.giveaways USING btree (chat_room_id, status);

CREATE INDEX idx_notifications_event ON public.notifications USING btree (event_id);

CREATE INDEX idx_notifications_push_due ON public.notifications USING btree (due_at) WHERE ((push_status)::text = 'PENDING'::text);

CREATE INDEX idx_notifications_user ON public.notifications USING btree (user_id, created_at DESC);

CREATE INDEX idx_push_subscriptions_user ON public.push_subscriptions USING btree (user_id);

CREATE INDEX idx_question_groups_room ON public.question_groups USING btree (chat_room_id, status);

CREATE INDEX idx_questions_classification_stage ON public.questions USING btree (chat_room_id, stage, id) WHERE (stage IN ('CANDIDATE', 'PENDING_EMBED'));

CREATE INDEX idx_questions_group ON public.questions USING btree (group_id, user_id);

CREATE INDEX idx_questions_room ON public.questions USING btree (chat_room_id);

CREATE INDEX idx_questions_user ON public.questions USING btree (user_id, chat_room_id);

CREATE UNIQUE INDEX uk_giveaways_one_active_first_come ON public.giveaways USING btree (chat_room_id) WHERE (((type)::text = 'FIRST_COME'::text) AND (status IN ('SCHEDULED', 'OPEN')));

CREATE UNIQUE INDEX uk_notifications_answer_started ON public.notifications USING btree (user_id, type, ref_id) WHERE ((type)::text = 'ANSWER_STARTED'::text);

CREATE UNIQUE INDEX uk_notifications_ref ON public.notifications USING btree (user_id, type, ref_id) WHERE (type IN ('WON', 'COUPON_ASSIGNED'));

CREATE UNIQUE INDEX uk_question_groups_answering_room ON public.question_groups USING btree (chat_room_id) WHERE ((status)::text = 'ANSWERING'::text);

CREATE TRIGGER finish_answer_on_room_end AFTER UPDATE OF status ON public.chat_rooms FOR EACH ROW WHEN ((((old.status)::text <> 'ENDED'::text) AND ((new.status)::text = 'ENDED'::text))) EXECUTE FUNCTION public.finish_answer_on_room_end();

ALTER TABLE ONLY public.chat_messages
    ADD CONSTRAINT chat_messages_chat_room_id_fkey FOREIGN KEY (chat_room_id) REFERENCES public.chat_rooms(id);

ALTER TABLE ONLY public.chat_messages
    ADD CONSTRAINT chat_messages_user_id_fkey FOREIGN KEY (user_id) REFERENCES public.users(id);

ALTER TABLE ONLY public.chat_room_participants
    ADD CONSTRAINT chat_room_participants_chat_room_id_fkey FOREIGN KEY (chat_room_id) REFERENCES public.chat_rooms(id);

ALTER TABLE ONLY public.chat_room_participants
    ADD CONSTRAINT chat_room_participants_user_id_fkey FOREIGN KEY (user_id) REFERENCES public.users(id);

ALTER TABLE ONLY public.chat_rooms
    ADD CONSTRAINT chat_rooms_host_id_fkey FOREIGN KEY (host_id) REFERENCES public.users(id);

ALTER TABLE ONLY public.coupons
    ADD CONSTRAINT coupons_giveaway_id_fkey FOREIGN KEY (giveaway_id) REFERENCES public.giveaways(id);

ALTER TABLE ONLY public.coupons
    ADD CONSTRAINT coupons_winner_id_giveaway_id_fkey FOREIGN KEY (winner_id, giveaway_id) REFERENCES public.giveaway_winners(id, giveaway_id);

ALTER TABLE ONLY public.giveaway_entries
    ADD CONSTRAINT giveaway_entries_giveaway_id_fkey FOREIGN KEY (giveaway_id) REFERENCES public.giveaways(id);

ALTER TABLE ONLY public.giveaway_entries
    ADD CONSTRAINT giveaway_entries_user_id_fkey FOREIGN KEY (user_id) REFERENCES public.users(id);

ALTER TABLE ONLY public.giveaway_winners
    ADD CONSTRAINT giveaway_winners_giveaway_id_fkey FOREIGN KEY (giveaway_id) REFERENCES public.giveaways(id);

ALTER TABLE ONLY public.giveaway_winners
    ADD CONSTRAINT giveaway_winners_user_id_fkey FOREIGN KEY (user_id) REFERENCES public.users(id);

ALTER TABLE ONLY public.giveaways
    ADD CONSTRAINT giveaways_chat_room_id_fkey FOREIGN KEY (chat_room_id) REFERENCES public.chat_rooms(id);

ALTER TABLE ONLY public.giveaways
    ADD CONSTRAINT giveaways_lineage_id_fkey FOREIGN KEY (lineage_id) REFERENCES public.giveaways(id);

ALTER TABLE ONLY public.giveaways
    ADD CONSTRAINT giveaways_replaces_giveaway_id_fkey FOREIGN KEY (replaces_giveaway_id) REFERENCES public.giveaways(id);

ALTER TABLE ONLY public.notifications
    ADD CONSTRAINT notifications_event_id_fkey FOREIGN KEY (event_id) REFERENCES public.chat_rooms(id);

ALTER TABLE ONLY public.notifications
    ADD CONSTRAINT notifications_user_id_fkey FOREIGN KEY (user_id) REFERENCES public.users(id);

ALTER TABLE ONLY public.push_subscriptions
    ADD CONSTRAINT push_subscriptions_user_id_fkey FOREIGN KEY (user_id) REFERENCES public.users(id);

ALTER TABLE ONLY public.question_groups
    ADD CONSTRAINT question_groups_chat_room_id_fkey FOREIGN KEY (chat_room_id) REFERENCES public.chat_rooms(id);

ALTER TABLE ONLY public.question_groups
    ADD CONSTRAINT question_groups_representative_question_id_fkey FOREIGN KEY (representative_question_id) REFERENCES public.questions(id);

ALTER TABLE ONLY public.questions
    ADD CONSTRAINT questions_chat_message_id_fkey FOREIGN KEY (chat_message_id) REFERENCES public.chat_messages(id);

ALTER TABLE ONLY public.questions
    ADD CONSTRAINT questions_chat_room_id_fkey FOREIGN KEY (chat_room_id) REFERENCES public.chat_rooms(id);

ALTER TABLE ONLY public.questions
    ADD CONSTRAINT questions_group_id_fkey FOREIGN KEY (group_id) REFERENCES public.question_groups(id);

ALTER TABLE ONLY public.questions
    ADD CONSTRAINT questions_user_id_fkey FOREIGN KEY (user_id) REFERENCES public.users(id);

ALTER TABLE ONLY public.room_cursor
    ADD CONSTRAINT room_cursor_chat_room_id_fkey FOREIGN KEY (chat_room_id) REFERENCES public.chat_rooms(id);

COMMIT;
