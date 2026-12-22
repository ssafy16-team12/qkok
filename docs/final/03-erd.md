# 03　데이터 모델과 ERD

[목차](README.md) · [PostgreSQL DDL](07-schema.sql) · [예시 레코드](dataset/sample-data.sql)

PostgreSQL 16과 pgvector에 마이그레이션을 적용한 뒤 실제 제약에서 추출했다. 기획 당시 11개 테이블에 저장 커서, 삭제 대기 이미지, 기기별 구독을 더해 **14개 테이블과 외래 키 24개**를 사용한다. V17은 회원의 탈퇴 시각을 추가한다.

## 호스트 답변 초안 DB

[MySQL 8.4 스키마](07-schema-mysql.sql)는 호스트가 생성한 AI 답변 초안을 별도로 기록한다. 아래 PostgreSQL 관계도의 행사·질문 묶음·회원과 번호로 연결하며, 서로 다른 DB 사이에 외래 키를 만들지 않는다. 한 묶음에 여러 초안이 생길 수 있다.

| ai_answer_drafts의 열 | 형식 | 의미 |
| --- | --- | --- |
| id | BIGINT, 기본 키 | 자동 증가하는 초안 번호 |
| event_id · group_id · host_user_id | BIGINT | 행사, 대표 질문이 속한 묶음, 요청한 호스트의 번호 |
| instruction · draft | VARCHAR(300) · TEXT | 개인정보를 가린 요청과 생성된 초안 |
| model · latency_ms | VARCHAR(50) · INT | 작성 모델과 호출 소요 시간(ms) |
| created_at | DATETIME(6) | 생성 시각(UTC) |

모든 열은 필수다. 요청 내용이 없으면 빈 문자열을 저장한다. 묶음별 생성 순 조회를 위해 그룹 번호와 생성 시각에 복합 인덱스를 둔다.

## 관계도 읽기

한 테이블이 영역을 연결하면 여러 그림에 다시 표시한다. 선 옆 이름은 자식 테이블의 참조 열이다. 원은 0개 허용, 막대는 1개, 갈래는 여러 개를 뜻한다. 각 그림은 주요 키를 표시한다. UK는 복합 유일 제약에 참여하는 열도 포함한다. 경품 계열의 자기 참조 두 개는 아래 표에서 별도로 설명한다.

### 회원 · 입장 · 채팅 · 알림

```mermaid
erDiagram
    chat_rooms ||--o{ chat_messages : "chat_room_id"
    chat_rooms ||--o{ chat_room_participants : "chat_room_id"
    chat_rooms ||--o{ notifications : "event_id"
    chat_rooms ||--o| room_cursor : "chat_room_id"
    users ||--o{ chat_messages : "user_id"
    users ||--o{ chat_room_participants : "user_id"
    users ||--o{ chat_rooms : "host_id"
    users ||--o{ notifications : "user_id"
    users ||--o{ push_subscriptions : "user_id"
    chat_rooms {
        bigint id PK
        bigint host_id FK
        varchar title
        varchar status
    }
    chat_messages {
        bigint id PK
        bigint chat_room_id UK, FK
        bigint chat_seq UK
        varchar client_msg_id UK
        bigint user_id UK, FK
        varchar content
        timestamptz deleted_at
    }
    chat_room_participants {
        bigint chat_room_id PK, FK
        bigint user_id PK, FK
    }
    notifications {
        bigint id PK
        bigint user_id FK
        bigint event_id FK
        varchar type
        bigint ref_id
    }
    room_cursor {
        bigint chat_room_id PK, FK
        varchar last_stream_id
        bigint last_chat_seq
    }
    users {
        bigint id PK
        varchar provider UK
        varchar provider_subject UK
        varchar nickname
        timestamptz deleted_at
    }
    push_subscriptions {
        bigint id PK
        bigint user_id FK
    }
```

### 질문 · 대표 · 답변

```mermaid
erDiagram
    chat_messages ||--o| questions : "chat_message_id"
    chat_rooms ||--o{ question_groups : "chat_room_id"
    chat_rooms ||--o{ questions : "chat_room_id"
    question_groups |o--o{ questions : "group_id"
    questions |o--o{ question_groups : "representative_question_id"
    users ||--o{ questions : "user_id"
    chat_messages {
        bigint id PK
        bigint chat_room_id UK, FK
        bigint chat_seq UK
        varchar client_msg_id UK
        bigint user_id UK, FK
        varchar content
        timestamptz deleted_at
    }
    questions {
        bigint id PK
        bigint chat_room_id FK
        bigint chat_message_id UK, FK
        bigint group_id FK
        bigint user_id FK
        varchar status
        varchar stage
        integer attempts
    }
    chat_rooms {
        bigint id PK
        bigint host_id FK
        varchar title
        varchar status
    }
    question_groups {
        bigint id PK
        bigint chat_room_id FK
        integer asker_count
        varchar status
        bigint representative_question_id FK
    }
    users {
        bigint id PK
        varchar provider UK
        varchar provider_subject UK
        varchar nickname
        timestamptz deleted_at
    }
```

### 경품 · 당첨 · 재고

```mermaid
erDiagram
    chat_rooms ||--o{ giveaways : "chat_room_id"
    giveaway_winners |o--o| coupons : "winner_id, giveaway_id"
    giveaways ||--o{ coupons : "giveaway_id"
    giveaways ||--o{ giveaway_entries : "giveaway_id"
    giveaways ||--o{ giveaway_winners : "giveaway_id"
    users ||--o{ giveaway_entries : "user_id"
    users ||--o{ giveaway_winners : "user_id"
    chat_rooms {
        bigint id PK
        bigint host_id FK
        varchar title
        varchar status
    }
    giveaways {
        bigint id PK
        bigint chat_room_id FK
        varchar type
        varchar prize_name
        varchar status
        bigint replaces_giveaway_id UK, FK
        bigint lineage_id FK
    }
    giveaway_winners {
        bigint id UK, PK
        bigint giveaway_id UK, FK
        bigint user_id UK, FK
        integer win_rank UK
        varchar status
    }
    coupons {
        bigint id PK
        bigint giveaway_id FK
        bigint winner_id UK, FK
        varchar status
    }
    giveaway_entries {
        bigint giveaway_id UK, PK, FK
        bigint user_id PK, FK
        integer seq UK
    }
    users {
        bigint id PK
        varchar provider UK
        varchar provider_subject UK
        varchar nickname
        timestamptz deleted_at
    }
    coupon_image_deletions {
        varchar image_key PK
        integer attempts
    }
```

| 자식 열 | 참조 | 개수와 의미 |
| --- | --- | --- |
| `giveaways.replaces_giveaway_id` | `giveaways.id` | 직전 경품 0~1개. 같은 경품에 대한 직접 대체는 최대 하나다. |
| `giveaways.lineage_id` | `giveaways.id` | 여러 대체 경품이 같은 최초 경품을 가리킬 수 있다. |

## 데이터가 연결되는 방식

- **회원과 행사**　사용자는 행사를 여러 개 만들 수 있다. 참여 이력은 행사와 사용자의 복합 키로 한 번만 남긴다. 호스트도 이력에 포함된다. V17 탈퇴 시 사용자 행의 식별값을 대체해 과거 기록의 참조를 유지한다.
- **채팅과 질문**　행사별 순번과 발신자의 재전송 ID를 각각 유일하게 관리한다. 한 채팅에서 질문은 최대 하나 생긴다. 질문에 묶음이 아직 없을 수 있다. 묶음의 대표 질문과 소속 질문은 서로 다른 두 외래 키로 연결한다.
- **경품과 쿠폰**　한 경품의 후보와 당첨자를 분리한다. 같은 사용자의 중복 당첨과 같은 순위의 중복을 막는다. 당첨자와 경품을 함께 참조해 다른 경품의 쿠폰을 연결할 수 없다. 대체 경품의 직전 경품과 최초 경품은 두 개의 자기 참조다.
- **알림**　회원과 행사만 외래 키로 연결한다. 알림의 `ref_id`는 답변 시작이면 질문 묶음, 당첨이면 당첨 기록, 쿠폰 지급이면 쿠폰을 가리킨다.
- **저장소 정리**　삭제 작업은 쿠폰 행 삭제 후에도 재시도할 수 있어 `image_key` 자체를 키로 둔다. 이 테이블에는 다른 테이블로 향하는 외래 키가 없다.

## 테이블별 열 사전

`?`는 NULL 허용을 뜻한다. PK는 기본 키, FK는 외래 키, UK는 유일 제약에 참여하는 열이다. 복합 키의 열은 조합으로 유일하다. 부분 유일 인덱스와 기본값은 [SQL](07-schema.sql)을 따른다.

### users · 회원과 탈퇴 시각

| 열 | 자료형 | 키 |
| --- | --- | --- |
| `id` | bigint | PK |
| `provider` | varchar(20) | UK |
| `provider_subject` | varchar(255) | UK |
| `nickname` | varchar(50) | — |
| `created_at` | timestamptz | — |
| `deleted_at` | timestamptz? | — |

### chat_rooms · 행사와 호스트

| 열 | 자료형 | 키 |
| --- | --- | --- |
| `id` | bigint | PK |
| `host_id` | bigint | FK |
| `title` | varchar(200) | — |
| `join_code` | varchar(20) | UK |
| `status` | varchar(20) | — |
| `started_at` | timestamptz? | — |
| `ended_at` | timestamptz? | — |
| `created_at` | timestamptz | — |
| `embedding_profile` | varchar(50) | — |
| `end_stream_id` | varchar(40)? | — |

### chat_room_participants · 행사별 입장 이력

| 열 | 자료형 | 키 |
| --- | --- | --- |
| `chat_room_id` | bigint | PK · FK |
| `user_id` | bigint | PK · FK |
| `joined_at` | timestamptz | — |

### chat_messages · 접수 순번별 원문

| 열 | 자료형 | 키 |
| --- | --- | --- |
| `id` | bigint | PK |
| `chat_room_id` | bigint | UK · FK |
| `chat_seq` | bigint | UK |
| `user_id` | bigint | UK · FK |
| `content` | varchar(500) | — |
| `client_msg_id` | varchar(64) | UK |
| `received_at` | timestamptz | — |
| `deleted_at` | timestamptz? | — |
| `created_at` | timestamptz | — |

### room_cursor · 마지막으로 저장한 위치

| 열 | 자료형 | 키 |
| --- | --- | --- |
| `chat_room_id` | bigint | PK · FK |
| `last_stream_id` | varchar(40) | — |
| `last_chat_seq` | bigint | — |
| `updated_at` | timestamptz | — |

### question_groups · 대표 질문과 답변 상태

| 열 | 자료형 | 키 |
| --- | --- | --- |
| `id` | bigint | PK |
| `chat_room_id` | bigint | FK |
| `representative_text` | varchar(500) | — |
| `asker_count` | integer | — |
| `status` | varchar(20) | — |
| `answer_started_at` | timestamptz? | — |
| `answered_at` | timestamptz? | — |
| `representative_question_id` | bigint? | FK |

### questions · 판별 결과와 벡터

| 열 | 자료형 | 키 |
| --- | --- | --- |
| `id` | bigint | PK |
| `chat_room_id` | bigint | FK |
| `chat_message_id` | bigint | UK · FK |
| `group_id` | bigint? | FK |
| `user_id` | bigint | FK |
| `status` | varchar(20) | — |
| `confidence` | real? | — |
| `stage` | varchar(20)? | — |
| `claim_token` | uuid? | — |
| `lease_until` | timestamptz? | — |
| `content_version` | bigint | — |
| `attempts` | integer | — |
| `next_attempt_at` | timestamptz | — |
| `last_error_code` | varchar(40)? | — |
| `retry_batch_limit` | integer? | — |
| `source` | varchar(10)? | — |
| `embedding` | vector(1536)? | — |
| `embedding_profile` | varchar(50)? | — |
| `embedding_version` | bigint? | — |
| `match_similarity` | double precision? | — |
| `joined_at` | timestamptz? | — |

### giveaways · 경품 조건과 마감 위치

| 열 | 자료형 | 키 |
| --- | --- | --- |
| `id` | bigint | PK |
| `chat_room_id` | bigint | FK |
| `type` | varchar(20) | — |
| `prize_name` | varchar(100) | — |
| `capacity` | integer | — |
| `winner_count` | integer | — |
| `opens_at` | timestamptz? | — |
| `status` | varchar(20) | — |
| `cutoff_seq` | bigint? | — |
| `ended_at` | timestamptz? | — |
| `created_at` | timestamptz | — |
| `cutoff_stream_id` | varchar(40)? | — |
| `opens_seq` | bigint? | — |
| `replaces_giveaway_id` | bigint? | UK · FK |
| `lineage_id` | bigint? | FK |

### giveaway_entries · 랜덤 후보 스냅샷

| 열 | 자료형 | 키 |
| --- | --- | --- |
| `giveaway_id` | bigint | UK · PK · FK |
| `user_id` | bigint | PK · FK |
| `seq` | integer | UK |
| `entered_at` | timestamptz | — |

### giveaway_winners · 당첨자별 지급·수령

| 열 | 자료형 | 키 |
| --- | --- | --- |
| `id` | bigint | UK · PK |
| `giveaway_id` | bigint | UK · FK |
| `user_id` | bigint | UK · FK |
| `win_rank` | integer | UK |
| `status` | varchar(20) | — |
| `filled_at` | timestamptz | — |
| `claimed_at` | timestamptz? | — |

### coupons · 쿠폰 재고와 배정

| 열 | 자료형 | 키 |
| --- | --- | --- |
| `id` | bigint | PK |
| `giveaway_id` | bigint | FK |
| `winner_id` | bigint? | UK · FK |
| `code` | character(64) | UK |
| `image_key` | varchar(255)? | — |
| `status` | varchar(20) | — |
| `assigned_at` | timestamptz? | — |
| `created_at` | timestamptz | — |
| `expires_at` | timestamptz? | — |

### coupon_image_deletions · 비공개 이미지 삭제 재시도

| 열 | 자료형 | 키 |
| --- | --- | --- |
| `image_key` | varchar(255) | PK |
| `attempts` | integer | — |
| `next_attempt_at` | timestamptz | — |
| `created_at` | timestamptz | — |

### notifications · 개인 알림과 발송 상태

| 열 | 자료형 | 키 |
| --- | --- | --- |
| `id` | bigint | PK |
| `user_id` | bigint | FK |
| `event_id` | bigint | FK |
| `type` | varchar(20) | — |
| `ref_id` | bigint | — |
| `created_at` | timestamptz | — |
| `read_at` | timestamptz? | — |
| `payload` | jsonb? | — |
| `due_at` | timestamptz? | — |
| `push_status` | varchar(20)? | — |
| `push_attempts` | integer | — |
| `push_claim_token` | uuid? | — |
| `push_lease_until` | timestamptz? | — |

### push_subscriptions · 기기별 푸시 구독

| 열 | 자료형 | 키 |
| --- | --- | --- |
| `id` | bigint | PK |
| `user_id` | bigint | FK |
| `endpoint` | varchar(2048) | UK |
| `p256dh` | varchar(128) | — |
| `auth` | varchar(64) | — |
| `created_at` | timestamptz | — |
| `last_success_at` | timestamptz? | — |
