# ROOM-101 행사 종료와 채팅 접수 차단

[상세 SPEC 8.2·16.11](../requirements/SPEC.md) · [기능명세서 ROOM-04](../requirements/기능명세서.md)

## 종료 요청과 응답

호스트가 본문 없이 `POST /api/events/{id}/end`를 호출한다. 요청에는 로그인 쿠키와 CSRF 헤더가 필요하다. 서버가 검증한 JWT의 사용자 번호와 `chat_rooms.host_id`를 비교한다. 성공 시 HTTP 200으로 다음과 같은 결과를 반환한다.

```json
{
  "id": 17,
  "status": "ENDED",
  "endedAt": "2026-12-19T06:00:00Z"
}
```

| 요청 상태 | 결과 |
| --- | --- |
| 인증 누락·무효 | 401 `UNAUTHENTICATED` |
| CSRF 검증 실패 또는 다른 사용자의 요청 | 403 `FORBIDDEN` |
| 없는 행사 | 404 `NOT_FOUND` |
| 시작 전 | 409 `INVALID_STATE` |
| 이미 종료된 행사 | 호스트에게 최초 종료 결과 반환. Redis 및 경품 변경 없음 |
| Redis 차단 결과 확인 실패 | 503 `CHAT_CLOSURE_UNAVAILABLE`. 동일 요청 재시도 |

## 접수를 닫는 순서

1. `RoomEndService`가 DB 트랜잭션을 열고 해당 행사 행을 `FOR NO KEY UPDATE`로 잠근다. 권한과 상태를 검사한다. 동시에 접수된 다른 종료 요청은 앞 요청이 커밋한 결과를 읽는다.
2. `ChatClosureService`가 [종료 Lua](../../backend/src/main/resources/lua/end_chat.lua)를 한 번 실행한다. DB 잠금을 보유한 상태에서 Redis를 호출하므로 Redis 응답 지연은 같은 행사의 상태 변경 대기 시간에도 영향을 준다.
3. `RoomRepository`가 행사에 `ENDED`, DB 종료 시각과 마지막 Stream ID를 기록한다. `GiveawayClosureService`가 같은 트랜잭션에서 진행 대상 경품만 취소한다. V8 트리거는 진행 중인 답변만 자동 완료한다. 행사와 답변, 취소된 경품의 종료 시각은 같다.
4. 커밋 후 응답한다. 이후 화면에 전달할 `EVENT_ENDED`의 전송 방식은 SPEC 7.3에서 다룬다. 채팅 접수 차단은 화면 갱신에 의존하지 않는다.

## 채팅 접수와 종료 경계

채팅 서버의 [접수 Lua](../../backend/src/main/resources/lua/accept_chat.lua)와 종료 Lua는 동일한 Redis와 `ChatKeys` 형식을 사용한다. 두 스크립트는 같은 행사 키를 대상으로 서로의 실행 중간에 끼어들 수 없다.

- 종료 Lua는 `room:{r}:chat`의 `XINFO STREAM`에서 `last-generated-id`를 읽고 `room:{r}:ended`에 `1`을 `NX`로 기록한다. 접수가 먼저 끝났다면 해당 채팅을 종료 경계에 포함한다. 차단이 먼저 끝났다면 신규 접수를 거절하고 순번과 Stream을 유지한다.
- Stream이 없으면 `0-0`을 저장한다. 모든 항목을 trim한 Stream은 마지막으로 발급한 ID를 유지하므로 마지막 메시지 조회로 종료 경계를 계산하지 않는다. 종료 경계는 채팅 순번이나 메시지 개수와 구분한다.
- 종료는 Stream을 지우거나 접수 차단 키에 만료 시간을 설정하지 않는다. CHAT-10은 저장·분류·전파가 끝난 뒤에만 정리하고 순번과 종료 표시에 7일 만료를 설정한다. 같은 메시지의 기존 접수 결과를 반환하는 기능은 CHAT-08에서 다룬다.

## 경품 판정과 행사가 동시에 끝날 때

| 종료 처리 시 확인한 경품 상태 | 처리 |
| --- | --- |
| `SCHEDULED`, `OPEN` | 해당 행사만 `CANCELLED`로 바꾸고 새 응모와 당첨 판정을 중단한다. 기존 당첨 인원과 배정 내역은 보존한다. |
| `CLOSED` | 마감 경계를 유지한다. 랜덤 경품은 기존 마감 위치까지 저장을 확인한 뒤 추첨한다. |
| `DRAWN`, `CANCELLED` | 상태와 기존 결과를 유지한다. |

행사와 경품을 함께 잠그는 코드는 행사 행을 먼저 잠근다. 경품 생성·시작은 행사 행을 `FOR SHARE`로 잠근 채 `LIVE`를 확인하고 쓰기까지 같은 트랜잭션에서 수행한다. 이렇게 해야 종료 직후 새 경품이 등록되는 일을 막을 수 있다.

선착순 판정과 랜덤 마감은 경품 행을 잠근 뒤 상태를 확인하거나, `WHERE status = 'OPEN'`으로 갱신한 행 수를 확인한다. 종료가 먼저 확정되면 신규 당첨이나 배정을 진행하지 않는다. 마감이 먼저 확정되면 종료 쿼리는 잠금 대기 후 조건을 다시 확인해 해당 경품을 건너뛴다. 이미 저장한 당첨자·쿠폰·알림은 변경하지 않는다.

## 실패와 재시도

- 차단 요청에 대한 응답만 유실될 수도 있다. 차단 여부를 확인할 수 없으면 DB 종료를 확정하지 않고 503을 반환한다.
- 차단 뒤 DB 쓰기가 실패하면 행사와 답변, 경품 변경을 함께 롤백한다. Redis 차단은 유지한다. 이때 DB는 일시적으로 `LIVE`여도 신규 채팅은 거절된다. 호스트는 같은 종료 API를 다시 호출한다. Stream이 보존되는 동안 새 접수가 없어 같은 경계로 복구할 수 있다.
- 커밋 뒤 응답만 유실됐다면 재시도 시 DB에 저장된 결과를 반환한다. Redis 데이터 자체가 유실된 경우에는 SPEC 10.1의 장애 복구 절차가 필요하다.

## 배포 및 통합 검증

[V9](../../backend/src/main/resources/db/migration/V9__add_room_end_stream_id.sql)는 `chat_rooms.end_stream_id VARCHAR(40)`을 추가한다. 기존 행은 NULL을 유지한다. 공유 DB에서는 선행 마이그레이션을 적용한 뒤 V9를 적용한다.

- `GoogleLoginTest`와 `RuntimeProfileTest`에서 JWT·CSRF와 API 전용 빈 등록을 확인한다.
- `RoomEndIntegrationTest`에서 실제 Redis 접수 Lua와 PostgreSQL을 사용한다. 빈 Stream과 trim, 동시 접수·종료, 권한 거절, Redis 오류, DB 롤백과 재시도, 다른 행사 격리와 결과 보존을 검증한다. 경품 판정과 마감은 별도 연결의 조건부 SQL로 경합을 재현한다. 실제 판정 워커와의 연동은 해당 기능 구현 후 검증한다.
- `RoomEndIntegrationTest`에서 `AnswerService`로 답변을 시작하고 `RoomEndService`로 행사를 종료한다. 답변과 행사의 완료 시각, 기존 수동 완료 시각 보존, 종료 재요청과 경품 취소 실패 시 답변 롤백을 함께 확인한다.
