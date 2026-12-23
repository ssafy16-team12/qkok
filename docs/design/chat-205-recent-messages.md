# 행사방 입장과 재연결 시 최근 채팅 복원

[CHAT-205](https://github.com/ssafy16-team12/qkok/issues/205) · [기능명세 CHAT-14·04·12](../requirements/기능명세서.md) · [SPEC 8.3·16.10](../requirements/SPEC.md)

## 화면에서 보이는 범위

| 상황 | 표시 방식 |
| --- | --- |
| 진행 중인 행사에 처음 접속, 새로고침, 실제 퇴장 후 재입장 | 호스트와 참여자에게 최근 50건까지 오름차순으로 보여 준다. 빈 방에는 구분선도 없다. |
| 일시 단절 후 재구독 | 기존 대화에 새로 받은 최근 50건을 합친다. 그보다 긴 공백은 최신 50건까지 보충한다. |
| 내 질문·경품·알림·당첨함을 보고 복귀 | 기존 연결과 읽던 위치를 유지한다. 화면에는 확정 채팅 최대 300건을 남긴다. |
| 종료된 행사 | 기존 행사 결과 조회 흐름을 유지한다. 종료 후 새 구독에는 이력을 제공하지 않는다. |

## 구독 응답에 이력을 포함하는 이유

입장 직후 별도의 최신 목록을 요청하면 그 사이에 응모가 몰려 입장 직전의 대화가 목록에서 밀릴 수 있다. 구독을 승인할 때 한 번에 경계와 이력을 확정하면 두 경로가 같은 순번을 기준으로 이어진다. 사용자가 입장할 때마다 전체 이력을 내려받거나 반복 조회하지 않는다.

```mermaid
sequenceDiagram
    participant U as 행사방 화면
    participant C as 채팅 서버
    participant R as Redis
    participant P as PostgreSQL
    U->>C: 개인 결과와 행사 채널 구독
    C->>P: 입장 기록 확인
    Note over C: 두 구독 등록 후 전파 커서 확보
    C->>R: 접수 순번과 최신 Stream 최대 50건
    C->>P: 진행 상태와 저장 완료 순번 확인
    opt 저장된 대화로 채울 자리가 있을 때
        C->>P: 경계 이하의 미삭제 채팅을 남은 수만큼 조회
    end
    C-->>U: 세션 전용 ROOM_JOINED (fromSeq, recent)
    C-->>U: CHAT_BATCH
    Note over U: 먼저 받은 배치도 경계 뒤 순번만 병합
```

예를 들어 120번까지 접수되고 117번까지 저장된 방이라면 118~120번은 Redis에서, 나머지 47건은 PostgreSQL에서 읽는다. 저장이 진행돼 커서가 122까지 가도 조회 상한은 120이다. 121번부터는 실시간 묶음으로 받는다.

- [서버](../../backend/src/main/java/com/team12/platform/chat/ws/RecentChatHistory.java)는 순번 키와 최신 Stream 순번 중 큰 값을 쓴다. 둘 다 비어 있으면 저장 완료 순번을 쓴다. 저장 완료 구간은 DB만 조회해 삭제·중복 처리한 채팅이 Stream에서 다시 나타나지 않게 한다.
- 이력은 입장 기록을 확인한 연결의 개인 주소로만 보낸다. 본인 행에만 전송 식별자 `ownClientMsgId`를 넣는다. 조회에 실패하면 `ROOM_JOIN_FAILED`로 기존 구독 재시도 절차를 따른다.
- [화면](../../frontend/src/participant/chatState.js)은 승인 전에 온 배치를 순번으로 보관한다. 경계 이하의 배치 항목은 버리고, 이력·배치·내 전송 응답은 같은 순번이면 한 행으로 표시한다. 응답을 잃은 내 전송은 식별자가 일치할 때만 대기 행을 없앤다.
- 읽기 전용 복원이다. 메시지를 재전송하거나 질문을 다시 분류하거나 경품을 재응모하지 않는다. 50건을 넘는 이력 탐색과 서버 재시작 이후 전파 커서 복구는 별도 범위다.

## 검증

- [실제 WebSocket·Redis·PostgreSQL](../../backend/src/test/java/com/team12/platform/chat/ws/ChatBroadcastIntegrationTest.java)에서 빈 방, 저장 직전 채팅, 삭제된 채팅, Stream 정리와 50건 경계를 확인한다.
- [상태 테스트](../../frontend/src/participant/chatState.test.js)에서 응답 유실과 역순 도착을, [화면 테스트](../../frontend/src/AppRoot.test.js)에서 두 역할의 구분선·중복 제거와 탭 전환을 확인한다.
- 부하를 측정할 때 개인 승인 응답의 최근 이력은 실시간 수신량에서 제외한다. 동시 입장 비용은 구독 승인 지연과 응답 크기로 측정한다.
