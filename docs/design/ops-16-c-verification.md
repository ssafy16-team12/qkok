# OPS-16 C 파트 통합 검증

[기능명세서 OPS-16](../requirements/기능명세서.md)과 [SPEC 20장](../requirements/SPEC.md#20-테스트-전략)의 검증 항목 중 C 파트(저장·추첨·쿠폰·현황판) 범위를 어떤 테스트가 확인하는지 정리한다. 입장·채팅 전파·AI·Push 발송은 각 파트 검증을 따른다.

모든 테스트는 실제 PostgreSQL·Redis(`TEAM12_RUN_INFRA_TESTS=true ./gradlew build`)로 실행한다.

## 종단 통합 테스트

[`GiveawayEndToEndIntegrationTest`](../../backend/src/test/java/com/team12/platform/giveaway/GiveawayEndToEndIntegrationTest.java)는 한 컨텍스트에 `api`·`persister` 프로필을 함께 띄운다. 흐름은 경품 API → 실제 채팅 접수 Lua(접수 서비스와 같은 키 6개) → 실제로 도는 Persister·추첨 Worker → 쿠폰 배정·당첨 알림·현황판·내 당첨이다. 쿠폰은 이미지 저장소 없이 DB에 넣는다.

| 시나리오 | SPEC | 확인 내용 |
| --- | --- | --- |
| 재고(3)가 정원(5)보다 적은 선착순에 동시 접수·재전송·시작 전 채팅·호스트 채팅 | A5·A17 | 중복 시작은 같은 경계, 당첨은 시작 뒤 첫 접수 순번 순으로 재고만큼, 시작 전 채팅·호스트 제외, 재전송은 `DUP`, 현황판 마스킹·지급 완료·수령 미확인, 내 당첨 1건 |
| 재고 0 시작, 시작 뒤 쿠폰 만료 | A17 | 재고 0은 `409 NO_AVAILABLE_COUPON`·`SCHEDULED` 유지·당첨 0, 배정 시각에 만료된 재고는 당첨·지급·알림 없이 마감 |
| 정원 5·재고 2·고유 후보 3(중복 채팅·호스트 포함), 마감 뒤 채팅 | A8·A18 | 후보 스냅샷은 마감 경계까지의 고유 후보, 당첨 `min(정원, 후보, 재고)`=2, 마감 뒤 채팅·호스트 제외 |
| 랜덤 후보 0명 | A8 | 당첨 0명으로 `DRAWN` |
| 선착순 당첨 3건 확정 뒤, 저장이 밀려 랜덤이 추첨 전(`CLOSED`)인 상태에서 채팅이 몰리는 중 행사 종료 | A19 | 종료 직후 선착순 `CANCELLED`·랜덤 `CLOSED`, 종료 전 확정된 당첨·배정 쿠폰·알림 기록이 종료 직후와 저장 재개 뒤 모두 그대로, 밀린 채팅을 저장해도 새 당첨 없음, 랜덤은 저장이 마감 경계에 닿은 뒤 `DRAWN`(후보는 마감 경계까지 채팅한 모든 참여자), 종료 경계 뒤 접수 없음·종료 뒤 접수 `ENDED`. 저장 지연은 Persister 임대를 테스트가 잡아 만든다 |

모든 시나리오 끝에 **지급 정합성 불변 조건**을 검사한다.

- 당첨자마다 배정 쿠폰 1장. 배정되지 않은 쿠폰은 당첨과 연결되지 않는다.
- `WON`·`COUPON_ASSIGNED` 알림 수는 당첨 수와 같고, 모두 payload·발송 시각(`due_at`)이 있는 발송 대기(`push_status`가 `PENDING`, `NULL` 불가)다. 쿠폰이 배정되지 않은 당첨에는 알림이 없다.
- `giveaways.winner_count`는 실제 당첨 수와 같다. 호스트 당첨은 없다.

## 기능별 테스트와의 대응

| 검증 항목 | 테스트 |
| --- | --- |
| 선착순 시작 경계(같은 마이크로초·순번), 계정당 1회, 재고 소진 마감 | `FirstComeJudgeIntegrationTest`, `GiveawayLifecycleDatabaseTest` |
| 대체 경품의 같은 계열 기존 당첨 제외 | `FirstComeJudgeIntegrationTest` |
| 랜덤 저장 경계 대기, 재실행 시 결과 보존, Worker 재시작·조회 순환 | `RandomDrawServiceDatabaseTest`, `RandomDrawWorkerTest` |
| 배정 실패 롤백(트랜잭션 시작 뒤 만료) | `FirstComeJudgeIntegrationTest` |
| 진행 중 선착순 쿠폰 등록·삭제 거절, 같은 코드 동시 등록(A4·A17) | `CouponServiceDatabaseTest` |
| 수령 확인 동시 요청·본인만 조회·서명 URL | `WinnerCouponServiceDatabaseTest` |
| 행사 종료와 판정·추첨 경합, 확정 결과 보존(A19) | `RoomEndIntegrationTest`(B 파트, ROOM-101) |
| 저장 지연·실패 후 재시도, 순번 충돌 시 방 멈춤, 종료 중 부분 커밋 없음, 장애 경보 | `ChatPersistWorkerRecoveryIntegrationTest`, `ChatPersistWorkerAlertTest`, `ChatBatchPersisterIntegrationTest` |
| 여러 Persister 중 하나만 저장(임대·커서 펜싱) | `ChatPersistWorkerIntegrationTest`, `ChatBatchPersisterIntegrationTest` |
| Redis 장애 대체 경품·미배정 쿠폰 이관 재실행(A20), 순번·Stream ID 복구 | `GiveawayRecoveryServiceDatabaseTest`, `ChatRecoveryServiceIntegrationTest` |
| 소비자 위치를 고려한 Stream 정리(A10 중 저장·분류·보관 여유) | `ChatStreamCleanupIntegrationTest` |
| 경품 화면 상태 이벤트(커밋 뒤 발행, 롤백 시 미발행) | `GiveawayRoomEventsIntegrationTest`, `RoomEventPublisherTest` |
| 현황판 마스킹·권한·발표 직후 조회 | `BoardServiceDatabaseTest`, `BoardLoadMeasurementTest` |
| 보관 기한 정리(쿠폰 이미지) | `CouponRetentionServiceDatabaseTest` |

## 검증하지 않은 범위

- 여러 API·Worker 인스턴스와 실제 HTTP·WebSocket을 거치는 부하(OPS-03).
- Push 실제 발송과 구독 정리(A3)는 A 파트 Push Worker 테스트를 따른다. 이 문서는 발송 대기 기록까지 확인한다.
- Chat 서버별 전파 위치(A10·A12)는 A 파트 범위다.
