# OPS-02 Redis 기계 장애 복구 도구

SPEC [10.1 런북](../requirements/SPEC.md#101-redis-기계-장애-런북-확정-adr-005)과 [16.12](../requirements/SPEC.md#1612-redis-장애-복구-도구)를 운영자가 한 단계씩 실행하는 관리 명령이다. 호스트 화면에는 노출하지 않는다. 질문 후보 복구(QA-105, `question-recovery`)와 같은 방식으로 단독 프로필로 실행한다.

## 실행

```bash
java -jar app.jar \
  --spring.profiles.active=redis-recovery \
  --spring.main.web-application-type=none \
  --command=<명령> --room-id=<행사 ID>      # 또는 --giveaway-id=<경품 ID>
```

- 다른 프로필과 함께 켜거나 웹 서버를 켜면 시작하지 않는다.
- 각 명령은 `Redis 장애 복구 command=... result=...` 로그로 이전 값과 새 값을 남긴다. 실패하면 0이 아닌 종료 코드로 끝난다.
- 모든 명령은 다시 실행해도 결과가 같다. 순번과 Stream 위치는 올리기만 한다.
- DB·Redis 접속 정보는 다른 역할과 같은 환경 변수(`DB_URL`, `REDIS_HOST` 등)를 쓴다.

## 순서

| 런북 단계 | 명령 | 하는 일 | 확인할 결과 |
| --- | --- | --- | --- |
| 1. 감지 | `inspect` | Redis 순번, Stream 마지막 ID·순번·접수 시각, DB 마지막 순번·접수 시각, Persister 커서, 임대 보유자, 정지·종료 표시 | 장애 전 값 기록 |
| 2. 접수 차단 | `pause-room` | `room:{r}:paused`를 세워 새 채팅을 `TEMPORARILY_UNAVAILABLE`로 거절 | `after=paused` |
| 3. Persister 정지 | `stop-persister` (`--persister-grace=8s`) | Persister 임대를 복구 도구 값(`recovery:…`, 만료 없음)으로 덮어쓴다. 맡고 있던 Persister는 다음 연장에서 임대를 잃고 멈추고, 진행 중 묶음은 커밋 또는 롤백으로 끝난다. 그 시간을 기다린다 | `after=recovery:…` |
| 4. 재시작 | (운영) | AOF로 Redis 기동 | |
| 5. 순번 복구 | `restore-seq` (`--seq-margin=1000`) | `max(Redis 순번, max(Stream 마지막 순번, DB 마지막 순번) + 여유값)`으로 올린다. 접수 정지 상태에서만 실행 | `before`→`after` |
| 6. Stream ID 복구 | `restore-stream-id` | Stream 마지막 발급 ID를 Persister 커서 이상으로 `XSETID`. Stream이 없으면 분류기 Consumer Group `classifier`와 함께 커서 위치로 만든다. 접수 정지 상태에서만 실행 | `MOVED`/`CREATED`/`KEPT` |
| 7. Persister 재시작 | `start-persister` | 복구 도구가 잡은 임대만 지운다. Persister가 남은 Stream을 저장·판정한다 | `inspect`로 커서가 Stream 끝에 닿았는지 확인 |
| 7. 진행 중 선착순 | `create-replacement-giveaway --giveaway-id=<선착순>` | 접수 정지(`pause-room`) 상태에서, Persister가 Stream 끝까지 저장·판정한 뒤에만 실행한다. 커밋 직전에 접수 정지를 다시 확인해 그사이 재개되었으면 롤백한다. 진행 중 선착순을 `CLOSED`로 닫고, 남은 자리(설정 정원 − 확정 당첨 수)로 준비 상태 대체 경품을 만들어 유효한 미배정 쿠폰을 옮긴다. 남은 자리가 없으면 닫기만 한다 | 대체 경품 ID, 옮긴 쿠폰 수 |
| 8. 랜덤 마감 뒤 추첨 전 | `reopen-random-giveaway --giveaway-id=<랜덤>` | `CLOSED → OPEN`, 마감 경계(`cutoff_seq`, `cutoff_stream_id`)를 지운다. 이미 추첨했으면 거절 | `after=OPEN` |
| 9. 분류 재실행 | (QA-105) | `question-recovery`로 장애 직전 구간 재분류 | |
| 10. 재개·기록 | `resume`, `inspect` | 접수 정지를 푼다. Persister가 멈춰 있으면 거절한다. 유실 구간(DB 마지막 접수 시각 ~ 장애 시각)을 기록한다 | `after=accepting` |

- 대체 경품과 랜덤 재마감은 호스트가 참여자에게 공지한 뒤 기존 화면에서 시작·마감한다. 재고가 없으면 시작이 `409 NO_AVAILABLE_COUPON`으로 거절된다.
- 같은 계열(원래 경품과 대체 경품, `lineage_id`)에서 이미 당첨된 사용자는 대체 경품에서 다시 당첨되지 않는다.
- 진행 중인 행사(`LIVE`)의 경품만 복구한다.
- 대체 경품 생성·원래 경품 마감·마감 무효는 방 화면에 `GIVEAWAY_ANNOUNCED`·`GIVEAWAY_CLOSED`·`GIVEAWAY_REOPENED`로 알린다(SPEC 8.3).

## 보존하는 것

- 장애 전에 커밋된 당첨, 쿠폰 배정, 알림은 바꾸지 않는다. 배정된 쿠폰과 만료·무효 쿠폰은 원래 경품에 남는다.
- 쿠폰 코드와 S3 이미지는 다시 등록하지 않고 경품 연결만 바꾼다.

## 범위 밖

- 감지 알림과 Redis 재기동 자체(OPS-01·OPS-13).
- Chat Server 전파 커서의 복구(16.10, CHAT-13).
- 질문 후보 재분류는 QA-105 도구를 쓴다.
