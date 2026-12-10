# 큐콕 ROOM-01 행사 생성 설계

로그인한 사용자가 행사 제목을 제출하면 새 행사를 만들고, 행사 ID와 참여 코드를 반환합니다. **행사가 생성되는 트랜잭션에서 호스트의 입장 기록도 함께 저장합니다.** 채팅 서버는 이 기록을 사용해 호스트와 일반 참여자의 구독을 같은 조건으로 검사할 수 있습니다. [행사 생성 기능명세](https://github.com/ssafy16-team12/qkok/blob/324b4b97f84e8091c089cecef8714a300455fd7d/docs/requirements/기능명세서.md#L61) · [행사 API와 채팅 권한](https://github.com/ssafy16-team12/qkok/blob/324b4b97f84e8091c089cecef8714a300455fd7d/docs/requirements/SPEC.md#L807)

## C 파트와 먼저 맞출 내용

| 확인 항목 | ROOM-01이 사용할 값과 조건 |
| --- | --- |
| Flyway V2 적용 시점 | 회의에서 정한 구조를 담은 V2 초안의 `users`, `chat_rooms`, `chat_room_participants`를 기준으로 합니다. #31에서 최종 테이블·컬럼·제약을 확인하고 통합 테스트에 적용합니다. |
| 행사와 호스트 | 인증된 내부 사용자 번호인 `users.id`를 `chat_rooms.host_id`에 저장합니다. DB가 행사 ID를 발급하고 새 행사 상태는 `SCHEDULED`입니다. `title`은 최대 200자이며, `join_code`는 최대 20자이고 DB의 `UNIQUE` 제약으로 중복을 막습니다. |
| 호스트 입장 기록 | `chat_room_participants`에 `(행사 ID, 호스트 사용자 ID)`를 저장합니다. 이 조합이 복합 PK이고 두 값에는 각각 행사·사용자 FK가 적용됩니다. `joined_at`에는 DB 기본값을 사용합니다. C의 선착순·랜덤 추첨은 `chat_rooms.host_id`를 기준으로 호스트를 제외합니다. |

공유된 V2 초안의 세 테이블로 행사와 호스트 입장 기록을 함께 저장할 수 있습니다. 기존 SPEC 8.2가 행사 생성 시 초기화하도록 명시한 `room_cursor`, `classifier_room_lease`와 `chat_rooms.embedding_profile`은 새 DDL에 없습니다. 행사 생성 구현은 공유된 V2 구조를 기준으로 하고, SPEC 8.2의 초기화 설명은 새 계약이 확정되면 맞춰 갱신합니다. [스키마 이슈 #31](https://github.com/ssafy16-team12/qkok/issues/31) · [기존 SPEC 행사 API](https://github.com/ssafy16-team12/qkok/blob/324b4b97f84e8091c089cecef8714a300455fd7d/docs/requirements/SPEC.md#L807)

## 구현 범위

1. **행사 생성 요청**은 `POST /api/events`에 `{title}`을 받습니다. 호스트 ID는 인증 결과에서 가져옵니다. 제목은 공백뿐인 요청을 거절하고 DB의 최대 200자 제약 안에서 받습니다. 성공 응답은 `201 Created`와 `{id, joinCode}`입니다. 앞뒤 공백을 제거한 제목을 저장합니다.
2. **참여 코드 발급**은 서버가 코드를 생성하고 DB의 유일 제약으로 확인합니다. 영문 대문자와 숫자로 8자를 무작위 생성합니다. 혼동하기 쉬운 `0`·`1`·`I`·`O`는 제외합니다. DB가 코드 충돌을 확인하면 새 코드로 재시도하며, 생성 시도는 최대 5회입니다.
3. **PostgreSQL 트랜잭션**에서 행사 한 행과 호스트 입장 한 행을 저장합니다. 하나라도 실패하면 모두 롤백합니다. REST와 저장 로직은 기존 `room.api`, `room.service`, `room.repository`에 두고, REST 진입점은 `api` 프로필에서 등록합니다.

일반 참여자의 입장·재방문은 `ROOM-05`, 참여 코드 조회는 `ROOM-02`, 행사 시작은 `ROOM-03`에서 다룹니다. 이번 범위에서 참여 인원 수 집계는 보류합니다. [행사 API 계약](https://github.com/ssafy16-team12/qkok/blob/324b4b97f84e8091c089cecef8714a300455fd7d/docs/requirements/SPEC.md#L807)

## 인증·채팅·질문 분류 연동

- **인증** · [PR #27](https://github.com/ssafy16-team12/qkok/pull/27)의 공통 검증 결과에서 사용자 번호를 가져옵니다. 컨트롤러는 서블릿의 인증된 `Principal`에서 내부 사용자 번호를 읽습니다. 브라우저의 쿠키를 이 인증 주체에 연결하는 REST 인증과 CSRF 검증은 AUTH 연동 범위입니다.
- **채팅 저장 위치** · 기존 설계의 `room_cursor`는 DB에 저장을 완료한 위치와 중복 처리 방지 기준을 맡았습니다. 새 DDL의 `giveaways.cutoff_seq`는 추첨의 마감 순번입니다. 채팅 저장 재개, 마감 순번까지의 저장 완료 판정, Stream 정리에 쓸 값과 저장 위치를 C·A의 실제 저장 계약에서 확인합니다.
- **질문 분류 결과 보호** · 기존 `classifier_room_lease`와 질문의 작업 선점 컬럼은 새 DDL에 없습니다. 지연된 AI 결과가 재시도 결과를 덮어쓰는 문제를 어떻게 막을지는 B가 분류 작업 계약에서 정합니다. 행사마다 임베딩 프로필을 고정할지도 질문 분류 설계에서 확인합니다.
- **Redis 그룹 초기화** · 기존 SPEC은 DB 커밋 후 `room:{id}:chat`에 `classifier` Consumer Group을 `0-0`에서 만들도록 제안합니다. V2 DDL은 Redis 설정을 다루지 않으므로, 회의에서 정한 초기화 주체와 시점을 확인합니다. 행사 생성 직후 초기화하는 경우에는 같은 행사 ID로 그룹 초기화를 재시도할 수 있도록 설계합니다.
- **A 파트 연동** · A의 채팅은 생성된 방 ID와 호스트 입장 기록을 사용할 수 있습니다. 생성 직후 상태는 `SCHEDULED`이며, 실제 채팅 전송 성공은 `ROOM-03`으로 `LIVE` 전환 후 검증합니다. 채팅 표시의 시작 경계는 실제 WebSocket 구독 승인 시점입니다. [채팅 접수 이슈 #37](https://github.com/ssafy16-team12/qkok/issues/37) · [SPEC 입장과 연결](https://github.com/ssafy16-team12/qkok/blob/324b4b97f84e8091c089cecef8714a300455fd7d/docs/requirements/SPEC.md#L921)

## 완료 조건과 테스트

| 검증 | 기대 결과 |
| --- | --- |
| 생성 성공 | 행사 ID와 참여 코드를 반환합니다. DB의 초기 상태는 `SCHEDULED`이며, 인증된 사용자가 호스트이고 입장 행은 한 건입니다. |
| 트랜잭션 중간 실패 | 호스트 입장 기록 저장이 실패하면 행사 행도 함께 롤백합니다. |
| 참여 코드 충돌 | DB 제약으로 같은 코드가 저장되지 않으며, 새 코드로 제한된 횟수만큼 재시도합니다. |
| 요청·권한 | 잘못된 제목은 `400 VALIDATION_FAILED`, 미인증 요청은 `401 UNAUTHENTICATED`를 반환합니다. 생성 요청에는 호스트 ID 입력을 받는 필드를 두지 않습니다. |
| 실행 역할 | REST 진입점이 API 프로필에서만 등록됩니다. |

PostgreSQL 통합 테스트는 격리 스키마에 V2 초안의 세 테이블을 생성해 검증합니다. 실제 V2를 적용한 환경에서도 같은 완료 조건을 확인합니다. Redis 초기화가 행사 생성 흐름에 속하면 DB 커밋 이후 실행 순서와 재시도도 검증합니다.
