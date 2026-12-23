# 행사 참여 플랫폼 SPEC (v1.3 기반)

방송 플랫폼에 독립적인 실시간 방송 참여 서비스(채팅 · AI 질문 응답 · 경품(선착순/랜덤) · 기프티콘 지급)의 통합 스펙이다. 팀 기획서(V1.0)와 맞췄다. 11/26 ~ 12/4 사이의 설계, ERD, 팀 회의 결정(ADR), 상세 설계를 이 문서 하나로 모았다.

## 0. 문서 정보

| 항목 | 내용 |
| --- | --- |
| 버전 | v1.3 (2026-12-04). v1.2 재검토(새 지적 9건, 부분 해결 10건)를 반영: 계열 조회, 재임베딩 수명, 종료 순서, 푸시 동시 발송, 수신자별 내용, 쿠폰 작업 잠금 시간, 종료 뒤 추첨, 알림 보관, 접수 결과 재조회. v1.2는 v1.1(구현용 세부 추가)에 구현 가능성 검토 22건을 반영: 분류기 임대 행 생성, 방 잠금 키 타입, 푸시 선점, 알림 수신자별 ID, 재임베딩, 같은 방 검증, 대표 질문 복구, 대체 경품 당첨자 제외, 종료 처리, 쿠폰 잠금 순서, 인증 라우팅, AI 기본 프로필 등 |
| 기준 | 원본 v1.3(2026-12-04), 팀 결정 ADR-001~013(12/2 ERD, 12/4 아키텍처 회의), 12/7 확인 사항·실시간 채팅 전파 회의 및 12/8 기능명세 범위·쿠폰 재고 정책. ADR은 12장, 변경이력은 문서 하단 |
| 함께 보는 문서 | [요약 SPEC](SPEC_요약.md), [기능명세서](기능명세서.md), [변경·누락 검증표](검증표.md) |
| 표기 | **[MVP]** 이번 구현 범위 / **[추후 구현]** 정책과 참조 계약 보존 / **[확정]** 팀 결정 / **[추천]** 설계안 / **[가정]** 초기 추정값 / **[미정]·[범위 확인]** 후속 결정 필요 |


---

## 1. 개요

### 1.1 서비스와 배경
- **방송은 기존 플랫폼에서, 참여는 우리 서비스에서.** 유튜브 라이브, 치지직 같은 방송 플랫폼은 영상 송출과 시청만 맡고, 채팅 · 질의응답 · 경품 이벤트는 호스트가 전달한 참여 코드를 사용하는 별도 웹 페이지에서 진행한다. 특정 방송 플랫폼의 API에 의존하지 않는다.
- **주요 대상:** 온라인 강연, 교육 설명회, 기술 세미나, 커뮤니티 행사.
- 출발점: 라이브 방송에서 운영진이 정답자·선착순 참여자에게 기프티콘을 **손으로** 나눠 주는 과정(예: SSAFY 유튜브 라이브)을 자동화한다.
- 네이버·올리브영 라이브 추첨에 대한 불신("정말 랜덤인가, 당첨자가 정말 받았나")에서 출발해, **당첨 결과와 지급·수령 상태를 투명하게** 보여 준다.
- 라이브 Q&A에서 같은 질문이 여러 번 올라오는 문제를 **자동 질문 추출·묶기**와 **답변 시작 알림**으로 해결한다.

### 1.2 목표
1. 1만 명이 동시에 참여하는 방에서 선착순 시작 직후 3초의 몰림을 처리한다. 참가자를 접수 순서대로 판정하고 경품 정원과 유효 재고를 넘기지 않으며 중복 없이 당첨시킨다.
2. 한 번 알린 당첨은 **어떤 장애에서도 취소되지 않는다.**
3. 호스트가 채팅을 읽지 않아도 **질문이 묶여서** 보이고, 답변을 시작하면 그 질문을 한 사람 모두가 알림 대상이 된다.
4. 당첨자는 쿠폰을 서비스 안에서 받고, 지급·수령 상태가 공개 현황판에 마스킹되어 보인다.

### 1.3 비목표
- 자체 영상 스트리밍, 외부 방송 플랫폼의 API·채팅 연동, 티켓 판매, 예약, 실물 배송, 기프티콘 구매·결제
- 개인 알림 채널은 웹 푸시만 포함(12/7). 이메일 및 개인 WebSocket 알림 제외. 선착순 예약 시작, 채팅 선별 전파 및 호스트의 채팅 삭제·질문 군집 수동 병합·분리·이동·수정, LLM 대표 질문 요약, 별도 진행자 역할 제외.
- 퀴즈·키워드 응모, 다른 경품 이벤트 간 재당첨 제한
- 랜덤 추첨 공개 검증(drand, 응모자 해시 공개) — 12/1 제거
- 접속 상태(온라인) 표시
- "질문으로 보내기" 버튼 — 질문 여부는 서비스가 판별한다 (12/4)
- 자체 AI 모델 운영 — 외부 API 호출 (ADR-011)

### 1.4 팀과 일정
- 3인 팀, 1인 주 10~15시간.
- **최종 발표: 2026-12-24.**

---

## 2. 용어

| 용어 | 뜻 |
| --- | --- |
| 방(행사, `chat_room`) | 방송(행사) 하나에 대응하는 참여 공간·채팅방. 동시에 최대 2개 |
| 채팅 순번(`chat_seq`) | 방 안에서 Redis가 접수 순간 매기는 번호. "누가 먼저"의 기준 |
| 접수 시각(`acceptedAt`) | 채팅 Lua 안에서 Redis `TIME`으로 찍은 시각. 선착순 시작 경계 판단에 사용 (DB `chat_messages.received_at`) |
| Stream | Redis Stream `room:{r}:chat`. Chat Server 전파, Persister 저장, AI 분류가 별도로 읽는 채팅 버퍼 |
| Persister | Stream을 순서대로 읽어 DB에 채팅을 묶음 저장하고, 같은 트랜잭션에서 선착순을 판정하는 워커 구성 요소. 방마다 하나 |
| 전체 채팅 배치 전파 | 각 Chat Server가 자체 읽기 커서로 방 Stream을 읽어 정상 접수 채팅을 묶어 전달한다. 각 구독자 화면에는 승인 시 최근 50건까지 복원하고 이후 접수된 채팅을 순서대로 표시한다. |
| 펜싱 | DB `room_cursor` 조건부 UPDATE로 "지금 처리 권한이 있는 쪽만 커밋"되게 하는 장치 |
| 경품(`giveaway`) | 선착순(`FIRST_COME`) 또는 랜덤(`RANDOM`). 정원 N = `capacity` |
| 질문 그룹 | 같은 질문을 묶은 단위. 호스트는 그룹 단위로 답변을 시작한다 |
| 답변 상태 | 질문 묶음별로 대기(`OPEN`), 답변 중(`ANSWERING`), 완료(`ANSWERED`)를 구분한다. 완료한 묶음은 다시 열지 않는다. |

---

## 3. 기능 요구사항

기획서 8장 기준. 역할은 주최자(호스트) / 참여자.

| ID | 영역 | 요구사항 | 상태 |
| --- | --- | --- | --- |
| 8.1 | 사용자·행사 | Google OAuth·JWT, 호스트·참여자 권한, 행사 생성·코드 입장·시작·종료와 입장 상태 복원 | [MVP]. Kakao·JWT 재발급·닉네임/행사 수정·QR·행사별 링크 공유는 [추후 구현]. JWT 세부 설계는 14장 |
| 8.2 | 채팅 | Redis 도배 방지, 노드별 XREAD와 전체 배치 전파, 입장·재구독 시 최근 50건 복원, 화면 중복 제거 | [MVP]. 전체 이력 탐색과 서버 전파 커서 복구는 [추후 구현]. 상세는 16.10 |
| 8.3 | 질문 추출 | 채팅에서 질문 자동 식별, 작성자 유지, 호스트 판별 실패·미분류 상태 표시 | [MVP]. 편입 전 후보 수동 판정은 [추후 구현] (8.2·16.6) |
| 8.4 | 질문 그룹화 | 의미 기반 묶기, 최초 질문을 대표로 표시, 질문자 수, 완료 군집에 동일·유사한 새 질문은 신규 군집으로 생성 | [확정] |
| 8.5 | 답변 관리 | 그룹별 답변 시작·수동 및 자동 완료와 구두 답변 상태 표시 | [MVP]. 선택적 텍스트 답변과 묶음 원문 펼치기는 [추후 구현] |
| 8.6 | 답변 알림 | 답변 시작 시점의 질문자에게 Web Push, 묶음·질문자별 중복 방지, 앱 내 본인 알림 내역·대상 연결 | [MVP]. 기기 알림 클릭 이동, 구독 해지·로그아웃 시 구독 정리, 답변 중 늦게 편입된 질문자 추가 알림과 읽음 처리 [추후 구현] |
| 8.7 | 경품 | 이름·정원, 선착순·랜덤, 재고 상한, 기존 화면의 경품 카드와 당첨 결과 | [MVP]. 개별 경품 취소·마감 묶음 개인 결과·호스트 랜덤 수동 추첨은 [추후 구현] |
| 8.8 | 쿠폰 | 이미지와 직접 입력 코드 등록·중복 검증, 등록 화면 재고 확인, 허용 상태의 배정 전 삭제, 당첨·배정·알림의 원자적 처리, 본인 쿠폰 열기 | [MVP]. 배정 전 편집·지급 대기·재배정·무효·수동 지급·신고·썸네일은 [추후 구현] |
| 8.9 | 수령 확인 | 당첨자 본인만 수령 확인, 확인 시각 기록, 지급 완료와 수령 확인 구분 | [확정] |
| 8.10 | 공개 현황판 | 행사 참여자에게 마스킹된 당첨자·경품·지급·수령 상태를 종료 이후에도 기간 제한 없이 제공 | [MVP]. 수령률은 [추후 구현] |
| 8.11 | 신뢰성 | 확정 결과 수정 제한과 상태 구분. 변경·취소 사유 이력은 별도 기능 | 결과 보호 [MVP]. 사유 이력은 [추후 구현]. 기존 status_history 테이블은 12/1 제거 |

### 3.1 경품 규칙 [확정]
- **선착순:** 호스트가 시작 버튼을 누르면 경품을 잠가 가용 재고를 확인한다. 0개면 시작을 거절하고 재고 부족을 표시한다. 시작 시 당첨 상한은 설정 정원과 해당 경품의 유효한 미배정 쿠폰 수 중 작은 값이다. 시작 이후의 유효 채팅을 순번으로 판정한다. 상한 도달 또는 가용 재고 소진 시 마감한다. 계정당 1회이며 모든 유효 채팅이 응모 수단이다.
- **랜덤:** 마감 시점 이전까지 해당 행사에서 채팅을 1회 이상 접수한 고유 계정을 대상으로 한다. 추첨 시점의 설정 정원·후보 수·가용 쿠폰 수 중 가장 작은 수만큼 SecureRandom으로 선정해 쿠폰을 함께 배정한다. 후보 또는 재고가 0이면 당첨 없이 종료한다.
- 시작한 경품은 설정을 바꿀 수 없다. 진행 중인 선착순의 쿠폰 추가·삭제를 차단한다. 행사 종료 시 준비·진행 중 경품의 신규 판정을 중단한다. 개별 경품 취소는 [추후 구현].
- 다른 이벤트에서 재당첨할 수 있다. 호스트는 응모 대상에서 제외한다. 장애 대체 경품은 같은 이벤트의 남은 자리로 처리한다(10.1).
- 쿠폰 등록은 **이미지 업로드 + 코드 직접 입력**으로 한다. 동일 코드를 중복 검증한다. 바코드 자동 인식은 필수 범위에서 제외한다(12/7).

### 3.2 기프티콘 관리 규칙
- [MVP] 호스트는 경품별로 이미지와 직접 입력 코드를 등록한다. 동일 코드는 두 번 등록되지 않는다. 경품 화면에서 수량·만료·배정 상태를 확인한다. 가용 재고는 해당 경품의 유효한 미배정 쿠폰이며, 만료가 지정된 경우 배정 시점에 만료되지 않아야 한다.
- [MVP] 경품 도메인은 호스트의 쿠폰 재고 조회와 행사 입장·재조회에 같은 가용 재고 기준을 적용한다. 조회문 실행 시작 시각을 기준으로 `AVAILABLE` 상태이고 만료일이 없거나 만료 시각이 아직 지나지 않은 쿠폰만 센다. 실제 배정 시에는 배정 시각을 기준으로 다시 확인한다.
- [MVP] 배정 전 AVAILABLE 쿠폰의 삭제와 S3 정리를 지원한다. 단 진행 중 선착순의 쿠폰 추가·삭제는 배정 여부와 관계없이 거절한다. 배정 완료 쿠폰의 수정·삭제는 허용하지 않는다.
- [MVP] 가용 쿠폰 한 장과 함께만 당첨을 커밋한다. 쿠폰이 없으면 당첨 행과 당첨·지급 알림을 남기지 않는다. 배정된 쿠폰 원본을 본인에게 제공하고 수령을 확인할 수 있다.
- [추후 구현] 배정 전 이미지 교체·만료일 수정, 썸네일, 지급 대기, 재고 추가의 순위순 배정과 재시도, 호스트 수동 지급, 호스트 VOID·대체 배정, 사용 불가 신고. 수동 지급 권한·대기 순서, 사유 기록 및 신고 처리 방식은 [미정]. 보관 정책에 따른 미배정 쿠폰의 VOID는 18장의 MVP 운영 처리다.

### 3.3 공개 현황판 표시 규칙
| 항목 | 규칙 |
| --- | --- |
| 볼 수 있는 사람 | 그 행사 참여자. 행사 종료 후에도 기간 제한 없이 조회 |
| 당첨자 | 닉네임 앞 2글자 + `***` (예: `개발***`). 닉네임이 2글자 이하면 첫 글자 + `***` |
| 경품 | 경품 이름 |
| 지급 상태 | [MVP] 지급 완료(`ASSIGNED`, `CLAIMED`). `COUPON_PENDING` 지급 대기는 [추후 구현] |
| 수령 상태 | [MVP] 수령 미확인(`ASSIGNED`), 수령 확인(`CLAIMED`). 지급 대기 상태의 표시 `-`는 [추후 구현] |
| 요약 | [추후 구현] 수령률 = 수령 확인 ÷ 지급 완료. 지급 대기는 분모에서 제외 |
| 공개하지 않는 것 | 기프티콘 원본 이미지·코드·바코드, 사용자 ID, 연락처 등 개인정보 |

### 3.4 질문·알림 규칙 [확정]
- 호스트가 답하거나 조치할 내용이 분명한 채팅을 질문으로 올린다. 질문 판별은 정밀도를 우선하며, 명확한 문의 누락을 확인하기 위해 재현율도 함께 본다.
- 같은 질문은 임베딩 유사도로 묶는다. 기준은 **"하나의 답변으로 해결할 수 있는 질문끼리"**다. 잘못 묶지 않는 쪽(정밀도)을 우선한다. large 행사에서는 규칙만으로 모호한 경우에 한해 적격 후보를 재판정한다. 편입 근거가 부족하면 새 그룹을 만든다(16.8).
- **실시간 군집 갱신의 뜻:** 새 질문이 들어올 때마다 기존 그룹에 넣거나 새 그룹을 만든다. 이미 만든 그룹을 주기적으로 다시 합치거나 나누지는 않는다(호스트가 보는 목록이 흔들리지 않게). 호스트의 군집 수동 병합·분리·이동·수정·제외·복원과, 이미 군집에 편입된 질문의 수동 문구 수정·제외·복원은 제외한다.
- **대표 질문:** 최초 질문의 문구를 그대로 대표로 보여 준다. 묶음의 원본 질문 펼치기는 [추후 구현].
- 호스트가 "답변하기(답변 시작)"를 누르면 시작 시점 그룹의 질문자에게 **답변 시작 알림**. 호스트가 직접 완료하거나 같은 행사에서 다음 답변을 시작하거나 행사를 종료하면 현재 답변이 완료된다. 완료 알림은 보내지 않는다.
- 알림 발송은 **Web Push만** 지원한다. 대상은 답변 시작·경품 당첨·기프티콘 지급 3종이다. Push 구독 여부와 독립적으로 앱의 본인 알림 목록을 제공한다. 답변 중 늦게 편입된 질문자는 현재 답변 상태를 내 질문에서 보며, 해당 시점의 별도 알림은 [추후 구현].
- **휴대폰 알림의 조건:** 웹 푸시는 Android·PC 브라우저에서는 바로 받지만, **iOS는 16.4 이상에서 홈 화면에 추가한 웹 앱만** 받는다. 아이폰 참여자에게는 홈 화면 추가 안내가 필요하고, 발표·시연에서도 이 조건을 밝힌다.
- 참여자는 **자기 질문**과 그 질문이 어느 그룹에 묶였는지, 답변 상태를 볼 수 있다.

---

## 4. 비기능 요구사항과 규모

### 4.1 입력값 [확정, 12/1]
| 항목 | 값 |
| --- | --- |
| 서비스 전체 동시 접속 | 2만 명 (상한) |
| 동시 진행 방 | 최대 2개 |
| 방당 동시 접속 | 최대 1만 명 |
| 평상시 채팅 | 접속자 1%가 분당 1건 |
| 선착순 시작 직후 | 접속자 절반이 3초 안에 채팅 |

### 4.2 계산
| 지표 | 값 |
| --- | --- |
| WebSocket 연결 | 2만 |
| 평상시 쓰기 | 방당 1.7건/s, 전체 3.3건/s |
| 버스트 쓰기 | **방당 1,667건/s × 3초**, 두 방 동시 최악 3,333건/s |
| 메시지마다 전원 전송한다면 | 원문 용량 추정 약 3,300만 건/s(두 방 총 ~3,333건/s × 방당 1만 명), 약 53Gbps [가정]. 배치로 WebSocket 전송 횟수를 줄여도 전체 수신 채팅 건수는 같다. 실제 배치 크기·전송량은 부하 테스트에서 측정 |
| 행사당 채팅 | 약 3.7만 행, 약 7.4MB |
| 랜덤 대상 | 방당 최대 1만 명 |
| **당첨 발표 직후 읽기 몰림** | 방 참여자 절반이 3초 안에 현황판·내 당첨을 조회한다고 가정하면 **방당 약 1,667건/s 읽기** [가정]. 대책 9.10 |

### 4.3 품질 목표 [추천, 초기 목표. 부하 테스트 결과에 따라 조정]
| 지표 | 목표 |
| --- | --- |
| 선착순 접수 → 당첨 커밋 | p99 ≤ 2초 |
| 당첨 커밋 → 알림 전달 | ≤ 3초(초기 목표). 구독자의 Push 서비스 수락과 기기 수신을 구분해 관측 |
| 랜덤 마감 → 추첨 가능(저장 완료) | p99 ≤ 3초 |
| 질문: 규칙으로 확실한 질문의 호스트 화면 표시 | 저장 후 약 1초 |
| 질문: 평상시 그룹 편입 (4.2 전체 약 3.3건/s) | p95 ≤ 5초 |
| 질문: 대규모 트래픽 시 그룹 편입 (4.2 두 방 합계 3초간 1만 건) | p95 ≤ 10초 |
| 질문 판별 정밀도 / 재현율 | ≥ 98% / ≥ 90% (동일한 정답 표본) |
| 그룹 편입 정밀도 | ≥ 95% |
| 당첨 발표 직후 현황판 조회 | p99 ≤ 1초 [추천] |

그룹 편입 지연은 Redis 채팅 접수부터 PostgreSQL에 최초 묶음 배정이 커밋될 때까지 측정한다. 새 묶음 생성도 포함한다. 저장 대기·재시도·외부 호출 시간까지 합친 질문별 지연을 부하 조건별로 따로 집계한다. 시험 전 조건을 정하고 예상 질문 수, 실제 반영 수, 미반영 사유와 질문 판별 모델 호출 비율을 함께 보고한다. [판정 기준과 근거](../adr/0005-question-grouping-latency.md)

### 4.4 유실 허용 범위 [확정, ADR-005]
- Redis가 도는 **기계가 죽을 때** 마지막 약 1초의 채팅 유실을 허용한다. 디스크가 밀리면 더 잃을 수 있고 보장된 상한은 없다 (Redis 공식 문서는 "1초 분량"이라고만 함).
- **확정된 당첨, 알림, 쿠폰 배정은 잃지 않는다** (모두 DB 커밋).

---

## 5. 아키텍처

### 5.1 구성도

```
                         브라우저 (참여자 / 호스트, 서비스 워커)
                                     │ HTTPS / WSS
                                     ▼
                         Nginx (/ws → 채팅, /api/** → API)
                ┌────────────────────┴────────────────────┐
        앱 서버 × N (같은 이미지)                                  
        ├─ 채팅 컨테이너 (profile: chat)   Lua 접수, 서버별 XREAD → 묶음 → WebSocket(STOMP)
        └─ API 컨테이너  (profile: api)    REST, 호스트 작업, 쿠폰 업로드, 답변 시작
                │                         │
                ▼                         ▼
        ┌──────────────── Redis (AOF everysec, noeviction) ────────────────┐
        │ 채팅 Stream · 순번 · 중복 확인 · 도배 제한 · 임대                   │
        │ 방 화면 상태 동기화의 Pub/Sub 사용은 별도 검토                       │
        └──────────────────────────────────────────────────────────────────┘
                ▲                         │
                │ 저장 XREAD / 질문 분류 XREADGROUP
                │ 채팅 전파와 별도
        워커 × 1 (같은 이미지)
        ├─ Persister        (profile: persister)   채팅 묶음 저장 + 선착순 판정 + 쿠폰 이미지 보관 정리
        ├─ 질문 분류기      (profile: classifier)  규칙 → LLM 판별 → 임베딩·그룹화
        └─ 푸시 발송기      (profile: push)        커밋된 알림 → 웹 푸시
                │
                ▼
        PostgreSQL (원본, pgvector)        S3 (쿠폰 이미지, 비공개)
        외부 API: LLM, 임베딩, 웹 푸시 서비스
```

**채팅 전파 경로**는 `Redis Stream → 각 Chat Server의 독립 XREAD → 채팅 묶음 → 해당 서버의 WebSocket 구독자`다. 저장·분류 워커의 처리 위치와 DB 커밋을 기다리지 않는다. 행사·경품·질문 군집의 실시간 화면 상태는 7.3의 별도 검토 범위다.

### 5.2 구성 요소 역할

| 구성 요소 | 하는 일 | 대수 | 상태 |
| --- | --- | --- | --- |
| Nginx | TLS 종료, WebSocket 업그레이드, 경로 기반 라우팅 | 1 | [확정] 선정 / 대수·설정 원문 설계 유지 |
| 채팅 컨테이너 | WebSocket 연결·Lua 접수, 방 Stream 독립 `XREAD`, 자체 구독자에게 전체 채팅 배치 전송 | ⌈2만 ÷ 노드당 연결 한계⌉ + 1. 한계 1만 가정 시 3 | [확정] 분리·배치 전파 / [가정] 대수 / [미정] 전송·복구 세부 |
| API 컨테이너 | REST 전부 (행사·경품·쿠폰·질문 그룹·알림 조회·구독) | 2 (가용성 최소) | [확정] 분리 / [추천] 대수 |
| 워커 | Persister, 질문 분류기, 푸시 발송기 | **1** | [확정] ADR-010. 서버 분리·병렬화는 측정 후 재논의 |
| Redis | 채팅 버퍼·순번·도배 방지·임대. 화면 상태 중계의 Pub/Sub 적용은 별도 검토 | 1 (t4g.small 2GB 가정) | [확정] Redis 사용 / [가정] 사양 |
| PostgreSQL | 원본 데이터, pgvector | 1 | [확정] ADR-009 |
| S3 | 쿠폰 이미지 (비공개, 서명 URL) | — | [확정] |

### 5.3 배포 원칙 [확정, ADR-008·010]
- **Spring Boot Docker 이미지는 하나.** API·Chat·Worker는 각각 컨테이너로 실행한다. `SPRING_PROFILES_ACTIVE`로 역할을 정한다 (`chat`, `api`, `persister`, `classifier`, `push`). 초기 Worker 하나에 Persister·분류기·푸시 발송기를 함께 실행한다.
- 워커 컨테이너는 환경 변수 `SPRING_MAIN_WEB_APPLICATION_TYPE=none`으로 웹 서버를 끈다 (프로필 파일에 넣지 않음: 프로필을 합쳐 켤 때 앱 웹 서버까지 꺼지므로).
- 채팅과 API를 나눈 이유: API 배포가 WebSocket 연결을 끊지 않고, 채팅 컨테이너만 따로 늘릴 수 있다.
- 행사 중 핫픽스는 가능한 한 API 컨테이너만 배포한다. 선착순 진행 중에는 채팅 컨테이너를 배포하지 않는다(운영자 확인, 자동 차단은 19장 추후 구현 OPS-06).

### 5.4 기술 스택

| 영역 | 선택 | 상태 |
| --- | --- | --- |
| 언어·프레임워크 | Java 21, Spring Boot 4.1.3, Spring AI 2.0.3 | [빌드 설정](../../backend/build.gradle) |
| 실시간 | WebSocket + STOMP, Spring 메시지 브로커(노드별) | [확정] |
| 메시지 버퍼 | Redis Stream | [확정] ADR-006 |
| 채팅 전파 | Chat Server별 Redis Streams `XREAD` → WebSocket(STOMP) 배치 전송 | [확정] 채팅 전파 경로에는 Redis Pub/Sub·공유 Consumer Group 미사용 |
| 화면 상태 동기화 | 질문 군집 갱신, 행사·경품 이벤트 및 당첨 결과 상태의 중계 방식 | [미정] Redis Pub/Sub 사용 여부 별도 검토(7.3) |
| 로그인 인증 | 동일 출처 쿠키의 JWT 서명·만료·Redis 폐기 여부를 REST와 WebSocket에서 확인한다. 재발급과 Rotation은 추후 구현 | [확정] JWT |
| DB | PostgreSQL + pgvector | [확정] ADR-009 |
| 보조 DB | MySQL 8.4 + MyBatis. 호스트 AI 답변 초안 기록(교육 과정 F1310)만 저장하고 핵심 데이터와 트랜잭션으로 묶지 않는다. 교육 과정의 MySQL, MyBatis 사용 요구를 이 범위에서 충족한다. `qkok.answer-draft.enabled`로 켜고 api 역할에만 등록한다 | [확정] 2026-12-22 |
| AI | 외부 LLM·임베딩 API, Spring AI `ChatModel`·`EmbeddingModel`. 벡터 검색은 `JdbcTemplate` 직접 SQL | [확정] ADR-011 |
| 평가 | Python 노트북 (운영과 같은 전처리·SQL) | [확정] |
| 객체 저장소 | S3 (로컬 MinIO) | [확정] |
| 웹 푸시 | VAPID + Java 웹 푸시 라이브러리 | [확정] 기능 / [미정] 라이브러리 |
| 메시지 큐 | Kafka 초기 제외, 향후 필요 시 도입 검토 | [확정] 초기 범위(ADR-006) |
| 프런트엔드 | Vue | [확정] |

---

## 6. 데이터 모델 (PostgreSQL)

초기 핵심 스키마는 Flyway `V2__create_core_schema.sql`(COMMON-31, 12/10)이다. 12/2 팀 ERD(MySQL 문법)를 기준으로 PostgreSQL 타입(`BIGINT GENERATED ALWAYS AS IDENTITY`, `TIMESTAMPTZ`)으로 옮기고, 키·UNIQUE·CHECK 제약과 MVP에 필요한 컬럼을 보강했다. "추가"는 ERD에 없던 항목이다.

현재 구조는 V2와 [후속 마이그레이션](../../backend/src/main/resources/db/migration)을 함께 본다. 6.5에 `room_cursor`(V6), 답변 알림(V7), Web Push 발송 컬럼과 구독(V12), 신규 행사 임베딩 기본값(V13) 등 적용 내역을 기록한다. 랜덤 마감 경계 `giveaways.cutoff_stream_id`(V14)와 대체 경품 계열 `lineage_id`(V15), 사용자별 참여 이력 인덱스(V16), 회원 탈퇴 표시 `users.deleted_at`(V17)도 적용했다. 변경 시 기존 파일을 유지하고 새 마이그레이션을 추가한다. `effective_capacity`는 두지 않는다(6.1 giveaways 참고).

### 6.1 테이블

**users** (사용자)
| 컬럼 | 타입 | 비고 |
| --- | --- | --- |
| id | BIGINT PK | |
| provider | VARCHAR(20) | `google`만 허용 (CHECK). Kakao 로그인은 진행하지 않는다(12/10) |
| provider_subject | VARCHAR(255) | 업체가 준 사용자 ID |
| nickname | VARCHAR(50) | 사용자가 수정할 때는 2~20자(AUTH-09) |
| created_at | TIMESTAMPTZ | |
| deleted_at | TIMESTAMPTZ | 회원 탈퇴 시각(V17). NULL이면 사용 중인 계정 |
- UK `(provider, provider_subject)`
- 탈퇴하면 행을 지우지 않고 익명화한다. `nickname`은 `탈퇴한 사용자`, `provider_subject`는 `withdrawn:{id}`로 바꿔 같은 Google 계정의 다음 로그인은 새 계정을 만든다(8.2 회원 탈퇴, 18장).

**chat_rooms** (방, 행사)
| 컬럼 | 타입 | 비고 |
| --- | --- | --- |
| id | BIGINT PK | |
| host_id | BIGINT FK users | |
| title | VARCHAR(200) | |
| join_code | VARCHAR(20) UK | 참여 코드 |
| status | VARCHAR(20) | `SCHEDULED`, `LIVE`, `ENDED`. 기본 `SCHEDULED` |
| started_at, ended_at | TIMESTAMPTZ NULL | |
| end_stream_id | VARCHAR(40) NULL | 종료 시점의 Redis Stream ID(V9). Stream이 없으면 `0-0`. 종료 전에는 NULL |
| created_at | TIMESTAMPTZ | |

**chat_room_participants** (참여자) — PK `(chat_room_id, user_id)`, `joined_at`. 호스트는 `chat_rooms.host_id`로 확인한다. 사용자별 참여 이력 조회용 인덱스 `(user_id, joined_at DESC, chat_room_id DESC)`(V16).

**chat_messages** (채팅)
| 컬럼 | 타입 | 비고 |
| --- | --- | --- |
| id | BIGINT PK | |
| chat_room_id | BIGINT FK | |
| chat_seq | BIGINT | Redis 순번. CHECK `>= 1` |
| user_id | BIGINT FK | |
| content | VARCHAR(500) | CHECK 1자 이상 |
| client_msg_id | VARCHAR(64) | **추가.** 재전송 중복 방지 (CHAT-08) |
| received_at | TIMESTAMPTZ | 채팅 Lua의 접수 시각(`acceptedAt`) |
| deleted_at | TIMESTAMPTZ NULL | ERD 유지. 채팅 삭제는 12/7 제외(16.7)라 MVP에서 쓰지 않는다 |
| created_at | TIMESTAMPTZ | 팀 ERD의 `create_at` 오타 수정 |
- UK `(chat_room_id, chat_seq)` — 랜덤 대상 조회, 지난 채팅 조회, 저장 멱등
- UK `(chat_room_id, user_id, client_msg_id)`

**question_groups** (질문 그룹)
| 컬럼 | 타입 | 비고 |
| --- | --- | --- |
| id | BIGINT PK | |
| chat_room_id | BIGINT FK | |
| representative_text | VARCHAR(500) | 최초 질문 문구 |
| asker_count | INT | 유효 질문의 고유 질문자 수. CHECK `>= 0` |
| status | VARCHAR(20) | `OPEN`, `ANSWERING`, `ANSWERED`, `EXCLUDED`. 기본 `OPEN` |
| answer_started_at, answered_at | TIMESTAMPTZ NULL | 최초 답변 시작과 완료 시각. 각 동작 전에는 NULL |

**questions** (질문)
| 컬럼 | 타입 | 비고 |
| --- | --- | --- |
| id | BIGINT PK | |
| chat_room_id, user_id | BIGINT FK | |
| chat_message_id | BIGINT FK UK | |
| group_id | BIGINT NULL FK | |
| status | VARCHAR(20) | `AUTO`, `HOST_EDITED`, `EXCLUDED` |
| confidence | REAL NULL | CHECK 0~1 |
- 분류 단계 및 작업 선점 컬럼은 QA-16의 Flyway V3에서 추가한다(6.5). 임베딩과 그룹 편입 컬럼은 QA-76의 Flyway V4에서 추가한다.

**giveaways** (경품)
| 컬럼 | 타입 | 비고 |
| --- | --- | --- |
| id | BIGINT PK | |
| chat_room_id | BIGINT FK | |
| type | VARCHAR(20) | `FIRST_COME`, `RANDOM` |
| prize_name | VARCHAR(100) | |
| capacity | INT | 설정 정원, CHECK `> 0` |
| winner_count | INT DEFAULT 0 | CHECK `BETWEEN 0 AND capacity`. 당첨 확정 트랜잭션에서 조건부 UPDATE로 증가 |
| opens_at | TIMESTAMPTZ NULL | 선착순 전용. 준비 중(`SCHEDULED`)에는 NULL, 시작 뒤(`OPEN`, `CLOSED`)에는 필수 |
| status | VARCHAR(20) | `SCHEDULED`, `OPEN`, `CLOSED`, `DRAWN`, `CANCELLED`. ERD의 `PAUSED`, `COMMITTED`는 폐기 |
| cutoff_seq | BIGINT NULL | 랜덤 전용, 마감 순간 방의 채팅 순번(Redis `room:{r}:seq`). 후보는 `chat_seq <= cutoff_seq` |
| ended_at, created_at | TIMESTAMPTZ | |
- 방당 준비·진행 중(`SCHEDULED`, `OPEN`) 선착순은 1개 (부분 UNIQUE 인덱스)
- **당첨 상한:** 별도 컬럼(`effective_capacity`)을 두지 않는다. 선착순 진행 중에는 쿠폰 추가·삭제가 막히므로 판정 묶음마다 남은 자리를 `min(capacity - winner_count, 유효 미배정 쿠폰 수)`로 계산한다. 경품 카드의 상한 표시도 같은 식으로 계산한다.

**giveaway_entries** (경품별 응모자 명단) — 랜덤 추첨 시 대상 스냅샷 보존 [확정]
| 컬럼 | 타입 | 비고 |
| --- | --- | --- |
| giveaway_id, user_id | BIGINT FK | PK `(giveaway_id, user_id)` |
| seq | INT | 후보 명단 안의 순서(0부터). CHECK `>= 0`, UK `(giveaway_id, seq)` |
| entered_at | TIMESTAMPTZ | |

**giveaway_winners** (당첨자)
| 컬럼 | 타입 | 비고 |
| --- | --- | --- |
| id | BIGINT PK | |
| giveaway_id, user_id | BIGINT FK | 둘 다 NOT NULL |
| win_rank | INT | 선착순: 당첨 순서 / 랜덤: 추첨 순서. CHECK `>= 1` |
| status | VARCHAR(20) | [MVP] `ASSIGNED`, `CLAIMED`. `COUPON_PENDING`은 추후 호환 상태 |
| filled_at | TIMESTAMPTZ | 당첨 시각 |
| claimed_at | TIMESTAMPTZ NULL | `CLAIMED`일 때만 값이 있음 (CHECK) |
- UK `(giveaway_id, win_rank)`, UK `(giveaway_id, user_id)` (계정당 1회), UK `(id, giveaway_id)` (쿠폰 복합 FK 대상)
- 당첨 시 INSERT (사전 슬롯 없음, ADR-004). ERD의 빈 슬롯(`EMPTY`, NULL `user_id`)은 쓰지 않는다.

**coupons** (쿠폰)
| 컬럼 | 타입 | 비고 |
| --- | --- | --- |
| id | BIGINT PK | |
| giveaway_id | BIGINT FK | |
| winner_id | BIGINT NULL UK | FK `(winner_id, giveaway_id)` → `giveaway_winners (id, giveaway_id)`. 같은 경품의 당첨자에게만 배정 |
| code | CHAR(64) UK | 직접 입력한 코드의 SHA-256 (중복 등록 방지). 전처리: NFKC 정규화 → 공백·하이픈 제거 → 대문자, 정규화 뒤 4~100자. 원문은 저장하지 않는다. 원문 표시 필요 여부 [미정] |
| image_key | VARCHAR(255) NULL | S3 비공개 키 (UUID). `AVAILABLE`이면 필수. 보관 기한 뒤 이미지를 지우면 NULL(18장) |
| status | VARCHAR(20) | `AVAILABLE`, `ASSIGNED`, `VOID`. 기본 `AVAILABLE` |
| assigned_at | TIMESTAMPTZ NULL | `ASSIGNED`이면 필수 |
| created_at, expires_at | TIMESTAMPTZ | |
- CHECK: `AVAILABLE`·`VOID`이면 `winner_id` NULL, `ASSIGNED`이면 `winner_id`와 `assigned_at` 필수

**notifications** (알림)
| 컬럼 | 타입 | 비고 |
| --- | --- | --- |
| id | BIGINT PK | |
| user_id | BIGINT FK users | |
| event_id | BIGINT FK chat_rooms | |
| type | VARCHAR(20) | `ANSWER_STARTED`, `WON`, `COUPON_ASSIGNED`(**추가**) |
| ref_id | BIGINT | 당첨: `giveaway_winners.id`. 지급: `coupons.id`. 답변 시작: `question_groups.id` |
| created_at | TIMESTAMPTZ | |
| read_at | TIMESTAMPTZ NULL | |
| payload | JSONB NULL | 알림 내용 (V7) |
| due_at, push_status | TIMESTAMPTZ NULL, VARCHAR(20) NULL | 발송 예정 시각과 상태 (V7) |
- 알림 유형별 부분 고유 인덱스로 `(user_id, type, ref_id)`의 중복을 막는다. 답변 시작은 같은 묶음의 질문자마다 한 건만 기록한다.
- 기존 발송 이력이 없는 레거시 행의 발송 상태는 자동으로 대기 처리하지 않는다.

### 6.2 정합성을 지키는 제약

| 지켜야 할 것 | 장치 |
| --- | --- |
| 정원·재고 초과 금지 | 경품 행 잠금, 유효·미배정 재고 선택과 쿠폰 배정·당첨을 같은 트랜잭션으로 처리. `winner_count` 조건부 UPDATE와 CHECK `winner_count <= capacity` |
| 같은 사람 중복 당첨 금지 | UK `(giveaway_id, user_id)` |
| 같은 쿠폰 두 번 배정 금지 | UK `coupons.winner_id`, CHECK 상태 일치 |
| 다른 경품의 쿠폰 배정 금지 | FK `coupons (winner_id, giveaway_id)` → `giveaway_winners (id, giveaway_id)` |
| 같은 코드 중복 등록 금지 | UK `coupons.code` (직접 입력한 코드 해시) |
| 선착순 판정 경계 | 시작 뒤 `opens_at` 필수 (CHECK), 방당 준비·진행 중 선착순 1개 (부분 UK) |
| 채팅 순번 중복 금지 | UK `(chat_room_id, chat_seq)`, CHECK `chat_seq >= 1` |
| 재전송 중복 | Redis 중복 확인 키 + UK `(chat_room_id, user_id, client_msg_id)` |
| 처리자 둘의 동시 커밋 | `room_cursor` 조건부 UPDATE (펜싱). 6.5에서 추가 |
| 알림 중복 | 사용자·유형·대상별 부분 고유 인덱스. 답변 시작은 질문 묶음 번호를 대상으로 사용 |
| 질문 중복 | UK `questions.chat_message_id` |

### 6.3 DDL (PostgreSQL 16 + pgvector)

`backend/src/main/resources/db/migration/V2__create_core_schema.sql`과 같다. `vector` 확장은 V1에서 생성한다. 아래와 파일이 다르면 마이그레이션 파일이 기준이다.

```sql
CREATE TABLE users (
    id               BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    provider         VARCHAR(20)  NOT NULL CHECK (provider = 'google'),
    provider_subject VARCHAR(255) NOT NULL,
    nickname         VARCHAR(50)  NOT NULL,
    created_at       TIMESTAMPTZ  NOT NULL DEFAULT now(),
    UNIQUE (provider, provider_subject)
);

CREATE TABLE chat_rooms (
    id         BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    host_id    BIGINT       NOT NULL REFERENCES users (id),
    title      VARCHAR(200) NOT NULL,
    join_code  VARCHAR(20)  NOT NULL UNIQUE,
    status     VARCHAR(20)  NOT NULL DEFAULT 'SCHEDULED'
               CHECK (status IN ('SCHEDULED', 'LIVE', 'ENDED')),
    started_at TIMESTAMPTZ,
    ended_at   TIMESTAMPTZ,
    created_at TIMESTAMPTZ  NOT NULL DEFAULT now()
);

CREATE TABLE chat_room_participants (
    chat_room_id BIGINT      NOT NULL REFERENCES chat_rooms (id),
    user_id      BIGINT      NOT NULL REFERENCES users (id),
    joined_at    TIMESTAMPTZ NOT NULL DEFAULT now(),
    PRIMARY KEY (chat_room_id, user_id)
);

CREATE TABLE chat_messages (
    id            BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    chat_room_id  BIGINT       NOT NULL REFERENCES chat_rooms (id),
    chat_seq      BIGINT       NOT NULL CHECK (chat_seq >= 1),
    user_id       BIGINT       NOT NULL REFERENCES users (id),
    content       VARCHAR(500) NOT NULL CHECK (char_length(content) >= 1),
    client_msg_id VARCHAR(64)  NOT NULL,
    received_at   TIMESTAMPTZ  NOT NULL,
    deleted_at    TIMESTAMPTZ,
    created_at    TIMESTAMPTZ  NOT NULL DEFAULT now(),
    UNIQUE (chat_room_id, chat_seq),
    UNIQUE (chat_room_id, user_id, client_msg_id)
);

CREATE TABLE question_groups (
    id                  BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    chat_room_id        BIGINT       NOT NULL REFERENCES chat_rooms (id),
    representative_text VARCHAR(500) NOT NULL,
    asker_count         INT          NOT NULL DEFAULT 0 CHECK (asker_count >= 0),
    status              VARCHAR(20)  NOT NULL DEFAULT 'OPEN'
                        CHECK (status IN ('OPEN', 'ANSWERING', 'ANSWERED', 'EXCLUDED')),
    answer_started_at   TIMESTAMPTZ,
    answered_at         TIMESTAMPTZ
);
CREATE INDEX idx_question_groups_room ON question_groups (chat_room_id, status);

CREATE TABLE questions (
    id              BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    chat_room_id    BIGINT      NOT NULL REFERENCES chat_rooms (id),
    chat_message_id BIGINT      NOT NULL UNIQUE REFERENCES chat_messages (id),
    group_id        BIGINT      REFERENCES question_groups (id),
    user_id         BIGINT      NOT NULL REFERENCES users (id),
    status          VARCHAR(20) NOT NULL CHECK (status IN ('AUTO', 'HOST_EDITED', 'EXCLUDED')),
    confidence      REAL        CHECK (confidence IS NULL OR confidence BETWEEN 0 AND 1)
);
CREATE INDEX idx_questions_room ON questions (chat_room_id);
CREATE INDEX idx_questions_group ON questions (group_id, user_id);
CREATE INDEX idx_questions_user ON questions (user_id, chat_room_id);

CREATE TABLE giveaways (
    id                 BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    chat_room_id       BIGINT       NOT NULL REFERENCES chat_rooms (id),
    type               VARCHAR(20)  NOT NULL CHECK (type IN ('FIRST_COME', 'RANDOM')),
    prize_name         VARCHAR(100) NOT NULL,
    capacity           INT          NOT NULL CHECK (capacity > 0),
    winner_count       INT          NOT NULL DEFAULT 0,
    opens_at           TIMESTAMPTZ,
    status             VARCHAR(20)  NOT NULL
                       CHECK (status IN ('SCHEDULED', 'OPEN', 'CLOSED', 'DRAWN', 'CANCELLED')),
    cutoff_seq         BIGINT,
    ended_at           TIMESTAMPTZ,
    created_at         TIMESTAMPTZ  NOT NULL DEFAULT now(),
    CHECK (winner_count BETWEEN 0 AND capacity),
    CHECK (type = 'FIRST_COME' OR opens_at IS NULL),
    CHECK (type = 'RANDOM' OR cutoff_seq IS NULL),
    CHECK (type <> 'FIRST_COME' OR status <> 'SCHEDULED' OR opens_at IS NULL),
    CHECK (type <> 'FIRST_COME' OR status IN ('SCHEDULED', 'CANCELLED') OR opens_at IS NOT NULL)
);
CREATE UNIQUE INDEX uk_giveaways_one_active_first_come
    ON giveaways (chat_room_id) WHERE type = 'FIRST_COME' AND status IN ('SCHEDULED', 'OPEN');
CREATE INDEX idx_giveaways_room ON giveaways (chat_room_id, status);

CREATE TABLE giveaway_entries (
    giveaway_id BIGINT      NOT NULL REFERENCES giveaways (id),
    user_id     BIGINT      NOT NULL REFERENCES users (id),
    seq         INT         NOT NULL CHECK (seq >= 0),
    entered_at  TIMESTAMPTZ NOT NULL DEFAULT now(),
    PRIMARY KEY (giveaway_id, user_id),
    UNIQUE (giveaway_id, seq)
);

CREATE TABLE giveaway_winners (
    id          BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    giveaway_id BIGINT      NOT NULL REFERENCES giveaways (id),
    user_id     BIGINT      NOT NULL REFERENCES users (id),
    win_rank    INT         NOT NULL CHECK (win_rank >= 1),
    status      VARCHAR(20) NOT NULL
                CHECK (status IN ('COUPON_PENDING', 'ASSIGNED', 'CLAIMED')),
    filled_at   TIMESTAMPTZ NOT NULL DEFAULT now(),
    claimed_at  TIMESTAMPTZ,
    UNIQUE (giveaway_id, win_rank),
    UNIQUE (giveaway_id, user_id),
    UNIQUE (id, giveaway_id),
    CHECK ((status = 'CLAIMED') = (claimed_at IS NOT NULL))
);
CREATE INDEX idx_giveaway_winners_user ON giveaway_winners (user_id);

CREATE TABLE coupons (
    id          BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    giveaway_id BIGINT       NOT NULL REFERENCES giveaways (id),
    winner_id   BIGINT       UNIQUE,
    code        CHAR(64)     NOT NULL UNIQUE,
    image_key   VARCHAR(255),
    status      VARCHAR(20)  NOT NULL DEFAULT 'AVAILABLE'
                CHECK (status IN ('AVAILABLE', 'ASSIGNED', 'VOID')),
    assigned_at TIMESTAMPTZ,
    created_at  TIMESTAMPTZ  NOT NULL DEFAULT now(),
    expires_at  TIMESTAMPTZ,
    CHECK ((status = 'AVAILABLE' AND winner_id IS NULL AND assigned_at IS NULL)
        OR (status = 'ASSIGNED' AND winner_id IS NOT NULL AND assigned_at IS NOT NULL)
        OR (status = 'VOID' AND winner_id IS NULL)),
    CHECK (status <> 'AVAILABLE' OR image_key IS NOT NULL),
    FOREIGN KEY (winner_id, giveaway_id) REFERENCES giveaway_winners (id, giveaway_id)
);
CREATE INDEX idx_coupons_pick ON coupons (giveaway_id, status, id);

CREATE TABLE notifications (
    id         BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    user_id    BIGINT      NOT NULL REFERENCES users (id),
    event_id   BIGINT      NOT NULL REFERENCES chat_rooms (id),
    type       VARCHAR(20) NOT NULL CHECK (type IN ('ANSWER_STARTED', 'WON', 'COUPON_ASSIGNED')),
    ref_id     BIGINT      NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    read_at    TIMESTAMPTZ
);
CREATE UNIQUE INDEX uk_notifications_ref
    ON notifications (user_id, type, ref_id) WHERE type IN ('WON', 'COUPON_ASSIGNED');
CREATE INDEX idx_notifications_user ON notifications (user_id, created_at DESC);
CREATE INDEX idx_notifications_event ON notifications (event_id);
```

### 6.4 상태 전이 [추천]

**chat_rooms**
| 지금 | 동작 | 다음 | 누가 |
| --- | --- | --- | --- |
| `SCHEDULED` | 시작 | `LIVE` | 호스트 |
| `LIVE` | 종료와 진행 중인 답변 자동 완료 | `ENDED` | 호스트 |
- 채팅은 `LIVE`에서만 받는다. 새 입장은 `SCHEDULED`, `LIVE`에서만 가능하고, 이미 입장한 사람은 `ENDED` 뒤에도 다시 들어와 볼 수 있다.
- `ENDED` 뒤에 할 수 있는 일은 15장 "행사 종료 뒤" 표를 따른다 (마감된 랜덤 추첨·확정 쿠폰 조회·수령 확인은 계속 가능. 재배정·호스트 무효는 추후 구현).

**giveaways (선착순)**
| 지금 | 동작 | 다음 | 누가 |
| --- | --- | --- | --- |
| (생성) | 경품 이름·정원 지정 | `SCHEDULED`(시작 전 준비, 예약 아님) | 호스트 |
| `SCHEDULED` | Redis 접수 경계(`opens_at`) 기록. 유효 재고 0이면 거절하고 상태 유지 | `OPEN` 또는 `SCHEDULED` | 호스트 |
| `OPEN` | `winner_count = capacity` 또는 유효 재고 소진 | `CLOSED` | Persister |
| `SCHEDULED`, `OPEN` | 행사 종료 시 신규 판정 중단·확정 당첨 보존. 경품 단독 취소 [추후 구현] | `CANCELLED` | 행사 종료 API 또는 호스트(추후) |
| `OPEN` | Redis 장애 런북 | `CLOSED` (+ 남은 자리로 새 경품) | 운영자 |
- `OPEN`에서 **`acceptedAt ≥ opens_at`**인 유효 채팅을 접수 순번 순으로 판정한다. `SCHEDULED`는 판정하지 않는다.
- 시작 전 준비 상태에서만 설정할 수 있다. 버튼으로 시작한 뒤 설정 변경은 허용하지 않는다.
- 대체 경품(`replaces_giveaway_id`가 있는 경품)은 원래 경품의 `lineage_id`를 이어받는다 (V15).

**giveaways (랜덤)**
| 지금 | 동작 | 다음 | 누가 |
| --- | --- | --- | --- |
| (생성) | 경품 생성 | `OPEN` | 호스트 |
| `OPEN` | 마감 (`cutoff_seq` 기록. `cutoff_stream_id`는 6.5 적용 후 함께 기록) | `CLOSED` | 호스트 |
| `CLOSED` | 저장 완료 확인 후 가용 재고까지 제한해 추첨 | `DRAWN` | Worker 자동. 호스트 API 수동 요청은 [추후 구현] (16.4) |
| `OPEN` | 행사 종료로 신규 진행 중단. 호스트 개별 취소는 [추후 구현] | `CANCELLED` | 행사 종료 API 또는 호스트(추후) |
| `CLOSED` | Redis 장애 뒤 마감 무효 (추첨 전에만) | `OPEN` (`cutoff_*` 지움) → 공지 후 다시 마감 | 운영자 (16.12) |

**giveaway_winners**
| 지금 | 동작 | 다음 |
| --- | --- | --- |
| (당첨) | 유효 쿠폰을 함께 배정한 경우에만 당첨 생성 | `ASSIGNED` |
| `COUPON_PENDING` | [추후 구현] 쿠폰 등록·재배정 | `ASSIGNED` |
| `ASSIGNED` | 당첨자 본인 수령 확인 | `CLAIMED` |
| `ASSIGNED` | [추후 구현] 호스트가 쿠폰 무효 | `COUPON_PENDING` → 즉시 재배정 시도 |

**coupons**
| 지금 | 동작 | 다음 |
| --- | --- | --- |
| (등록) | 이미지 업로드 + 코드 입력·중복 검증 | `AVAILABLE` |
| `AVAILABLE` | 배정 | `ASSIGNED` |
| `AVAILABLE` | 삭제 [MVP, 진행 중 선착순 제외]. 이미지·만료일 수정은 [추후 구현] | `AVAILABLE` / (행과 S3 삭제) |
| `AVAILABLE`, `ASSIGNED` | [추후 구현] 호스트 무효 처리. [MVP] 18장 보관 기간 만료 시 미배정 쿠폰의 시스템 VOID | `VOID` (`winner_id` → `voided_winner_id`: 호스트 처리 시, 6.5 적용 후) |
- `CLAIMED`된 당첨의 쿠폰은 무효 처리할 수 없다 (이미 받았음).

**question_groups**
| 지금 | 동작 | 다음 |
| --- | --- | --- |
| (생성) | 새 질문이 어느 그룹에도 맞지 않음 | `OPEN` |
| `OPEN` | LIVE 행사에서 호스트가 답변 시작 | `ANSWERING` |
| `ANSWERING` | 호스트의 수동 완료, 같은 행사의 다른 묶음 답변 시작 또는 행사 종료 | `ANSWERED` |
- 행사당 답변 중인 묶음은 최대 하나다. 같은 묶음의 시작 재요청은 상태를 바꾸지 않는다. 완료한 묶음은 다시 열지 않는다.
- 군집의 수동 제외·복원과 군집에 이미 편입된 질문의 수동 편집·제외·복원은 구현 범위에서 제외한다.
- 대표는 최초 질문이다.
- `EXCLUDED`는 ERD에서 가져온 상태다. 전이 규칙은 B 파트가 질문 기능에서 정한다.

**questions.stage** (Flyway V3. V2의 `questions.status`는 `AUTO`, `HOST_EDITED`, `EXCLUDED`)
| 지금 | 동작 | 다음 |
| --- | --- | --- |
| (규칙 판별) | 확실한 질문 | `PENDING_EMBED` (`source = RULE`) |
| (규칙 판별) | 애매함 | `CANDIDATE` |
| `CANDIDATE` | LLM Y / N | `PENDING_EMBED` (`source = LLM`) / `REJECTED` |
| `CANDIDATE` | LLM 3회 실패 | `UNVERIFIED`(호스트에게만 보임) |
| `UNVERIFIED` | 호스트가 질문으로 인정 / 아님 [추후 구현] | `PENDING_EMBED` / `REJECTED` |
| `PENDING_EMBED` | 임베딩 후 편입 | `GROUPED` |
| `PENDING_EMBED` | 임베딩 5회 실패 | `FAILED` (묶이지 않은 질문으로 보임) |

- **군집에 편입되기 전 `UNVERIFIED` 후보의 수동 판정을 채택하는 경우:** 같은 트랜잭션에서 `content_version + 1`, `claim_token = NULL`, `lease_until = NULL`, `attempts = 0`, `next_attempt_at = now()`, `last_error_code = NULL`을 적용한다. 이전 외부 호출의 결과는 반영하지 않는다.
- 단계가 넘어갈 때(`CANDIDATE → PENDING_EMBED` 등) `attempts = 0`, `next_attempt_at = now()`, `claim_token`, `lease_until`을 초기화한다. 재시도 한도는 단계마다 따로 센다.

**notifications.push_status** (6.5 적용 후)
| 지금 | 동작 | 다음 |
| --- | --- | --- |
| (생성) | `ANSWER_STARTED`, `WON`, `COUPON_ASSIGNED` | `PENDING`(`due_at = now()`) |
| `PENDING` | 발송 성공 / 구독 없음 | `SENT` / `SKIPPED` |
| `PENDING` | 발송 3회 실패 | `FAILED` |

### 6.5 V2 이후 마이그레이션

**QA-16 적용 구조.** V3는 질문 행에 분류 단계와 작업권·재시도 정보를 저장합니다. 기존 질문의 분류 단계는 미지정 상태로 두고, 이후 QA-12가 분류 단계가 있는 행을 등록합니다.

| 필드 | 의미 |
| --- | --- |
| `stage` | `CANDIDATE`부터 `GROUPED`까지의 처리 단계 또는 실패·제외 결과입니다. |
| `claim_token` · `lease_until` | 선점마다 발급하는 UUID와 DB 기준 만료 시각입니다. 두 값은 동시에 기록하고 동시에 비웁니다. |
| `content_version` | 사람이 질문을 변경하기 전에 시작된 AI 결과를 거르기 위한 내용 버전입니다. |
| `attempts` · `next_attempt_at` · `last_error_code` | 처리 단계별 시도 횟수, 다음 시도 가능 시각, 마지막 실패 이유입니다. |
| `retry_batch_limit` | 전체 마감 때문에 미처 호출하지 못한 질문이 다음에 속할 수 있는 최대 묶음 크기입니다. |

별도 행사 임대 테이블을 두는 설계에서, 질문 행의 토큰과 기존 행사 잠금을 함께 사용하는 설계로 변경했습니다. 행사 생성 시 작업권 행을 초기화하는 의존성이 줄고, 한 행사에서 질문별 작업권을 확인하고 새 묶음을 선점하는 과정만 짧게 직렬화합니다. 외부 호출 중에는 잠금을 해제합니다.

**Flyway V4 · GMS 임베딩과 그룹 편입**

- `chat_rooms.embedding_profile`은 행사별 모델과 전처리를 고정한다. V4의 기본값 `oai-te3s-1536-sym-v1`은 기존 행사에 유지하고 V13부터 새 행사의 기본값만 변경한다.
- `questions`에 판별 근거 `source`(`RULE` 또는 `LLM`), `embedding` VECTOR(1536), `embedding_profile`, `embedding_version`, `match_similarity`, `joined_at`을 저장한다. 임베딩 버전은 해당 질문의 내용 버전과 비교한다. `PENDING_EMBED` 중 현재 버전과 프로필에 맞는 벡터가 저장된 질문은 그룹 편입 순서를 기다리며 외부 호출에서 제외한다.
- `question_groups.representative_question_id`는 새 묶음을 생성할 때 최초 편입 질문을 참조한다. 묶음이 이미 존재하는 V2 데이터에는 기존 대표 문구를 유지한다.
- V4는 QA-16의 V3 적용을 전제로 한다.

**Flyway V5 · 쿠폰 이미지 삭제 예정 (GIFT-46)**

- `coupon_image_deletions`: `image_key` VARCHAR(255) PK, `attempts` INT, `next_attempt_at`, `created_at`. 지워야 할 S3 키를 보존해 객체 삭제가 실패해도 다시 시도한다.
- 쿠폰 행 삭제, 보관 기한에 따른 `VOID`·이미지 비우기와 **같은 트랜잭션**에서 키를 넣고, 객체 삭제에 성공한 뒤에만 지운다.
- 업로드할 키는 업로드 전에 `next_attempt_at = now() + 1시간`으로 넣고, 쿠폰 INSERT와 같은 트랜잭션에서 뺀다. 이미 빠져 있으면(정리 작업이 먼저 지운 경우) 등록을 롤백한다. 그래서 중복 코드·업로드 실패·트랜잭션 실패로 남은 객체도 같은 경로로 지워진다.

**Flyway V6 · Persister 저장 위치 (CHAT-97)**

- `room_cursor`: `chat_room_id` PK FK, `last_stream_id` VARCHAR(40) 기본 `'0-0'`, `last_chat_seq` BIGINT 기본 0, `updated_at`. 채팅 저장과 같은 트랜잭션에서 조건부 UPDATE로 펜싱한다(16.2).
- `last_chat_seq`는 처리를 마친 마지막 채팅 순번이다. 같은 `clientMsgId` 재전송이 새 순번으로 들어와 저장을 건너뛴 경우도 포함한다. 질문 분류기는 순번의 `chat_messages` 행이 없을 때 이 값(`ChatPersistProgress.isPersisted`)으로 "아직 저장 전"과 "재전송이라 건너뜀"을 구분해, 건너뛴 레코드를 처리 완료로 본다. 첫 조회와 진행 확인 사이에 Persister가 커밋할 수 있으므로, 진행을 확인한 뒤 행을 다시 읽어도 없을 때만 건너뛴 레코드로 판정한다(커서와 채팅 행은 같은 트랜잭션에서 커밋된다).
- 행은 방 생성 때가 아니라 **Persister가 방을 처음 맡을 때** `INSERT ... ON CONFLICT DO NOTHING`으로 만든다. 행사 생성 코드(B)를 바꾸지 않고, 채팅이 없는 방에는 행을 만들지 않는다.

**Flyway V7 · 답변 시작 알림**

- 기존 `question_groups`에 답변 상태와 시각을 기록한다. `notifications`에 알림 내용·발송 예정 시각·발송 상태를 추가한다. 기존 알림은 새 컬럼을 비워 두어 재발송을 피한다.
- `ANSWER_STARTED`에 묶음·질문자별 고유 인덱스를 추가한다. [답변 처리 설계와 검증](../design/qa-99-answers.md)을 참조한다.

**Flyway V8 · 답변 자동 완료**

- `question_groups(chat_room_id) WHERE status = 'ANSWERING'` 부분 고유 인덱스로 행사당 진행 중인 답변을 한 건으로 제한한다.
- `chat_rooms.status`가 `ENDED`로 바뀌면 `finish_answer_on_room_end` 트리거가 같은 트랜잭션에서 해당 행사의 진행 중인 답변을 완료한다. 다른 행사와 대기·완료된 묶음은 변경하지 않는다.

**Flyway V9 · 행사 종료 경계**

- `chat_rooms.end_stream_id`에 종료 시점의 마지막 채팅 Stream ID를 기록한다. 기존 행의 값은 NULL로 유지한다.

**Flyway V12 · Web Push 발송 (NOTI-01, NOTI-09)**

- `notifications`에 `push_attempts` INT 기본 0, `push_claim_token` UUID, `push_lease_until`과 `PENDING` 발송 대기 부분 인덱스를 추가한다.
- `push_subscriptions`: `id`, `user_id` FK, `endpoint` VARCHAR(2048) UK, `p256dh`, `auth`, `created_at`, `last_success_at`. 같은 `endpoint`는 마지막으로 등록한 사용자 한 명의 구독이다.
- [V12 적용 SQL](../../backend/src/main/resources/db/migration/V12__add_push_delivery.sql) 기준이다. 후속 작업은 병합 전에 기준 브랜치의 최신 버전과 중복을 확인하고, 이미 적용한 파일을 변경하지 않는다.

**[Flyway V13](../../backend/src/main/resources/db/migration/V13__default_new_room_embedding_profile.sql) · 신규 행사의 임베딩 기본값**

- `chat_rooms.embedding_profile`의 기본값만 `oai-te3l-1536-sym-v1`로 바꾼다. 기존 행과 임베딩은 그대로 둔다. 적용 전의 예약 행사도 기존 프로필을 유지한다. [프로필 전환과 배포 순서](../adr/0007-semantic-placement.md)
**Flyway V14 · 랜덤 마감 Stream 위치 (EVT-41)**

- `giveaways.cutoff_stream_id` VARCHAR(40): 랜덤 마감 순간의 Redis Stream 위치. 추첨 Worker는 `room_cursor.last_stream_id`가 이 위치에 도달한 뒤에만 추첨한다(16.4). 랜덤이 아니면 NULL(CHECK).
- `giveaways.opens_seq` BIGINT: 선착순 시작 순간의 채팅 순번. Redis `TIME`과 함께 Lua 하나로 읽어, 이 순번보다 큰 채팅만 응모로 판정한다. 선착순이 아니면 NULL(CHECK).
- V10·V11은 쓰지 않는다. 먼저 병합된 V12·V13 뒤로 번호를 다시 매겼다(위 V12의 번호 규칙).

**Flyway V15 · 장애 뒤 대체 경품 (EVT-41, OPS-02)**

- `giveaways.replaces_giveaway_id` BIGINT UNIQUE FK: 이 경품이 대신하는 진행 중이던 선착순. 원래 경품당 대체 경품은 하나라 복구를 다시 실행해도 새로 만들지 않는다.
- `giveaways.lineage_id` BIGINT FK: 원래 경품 계열의 첫 경품 ID. 같은 계열의 기존 당첨자는 대체 경품에서 다시 당첨되지 않는다(16.3). 두 컬럼은 함께 채우거나 함께 비운다(CHECK).

**Flyway V16 · 사용자별 참여 이력 (ROOM-05)**

- 인덱스 `idx_chat_room_participants_user (user_id, joined_at DESC, chat_room_id DESC)`: 참여한 행사 목록(`GET /api/me/events`)을 사용자별 최근 입장 순으로 읽는다. 기본 키 `(chat_room_id, user_id)`는 행사 기준이라 사용자 기준 조회에 쓰이지 않는다. 컬럼은 바꾸지 않는다.

**Flyway V17 · 회원 탈퇴 표시 (AUTH-185)**

- `users.deleted_at` TIMESTAMPTZ NULL: 탈퇴한 계정을 표시한다. 행사·참여·채팅·당첨·쿠폰·알림이 `users`를 FK로 참조하고 현황판 기록을 보존해야 하므로(18장) 행은 남긴다. 사용자 조회(`GET /api/me`), 닉네임 수정, 행사 생성은 `deleted_at IS NULL`인 계정만 허용한다.

**후속 마이그레이션 예정**

아래 항목은 후속 기능 작업에서 담당 파트가 새 마이그레이션으로 추가하고, 이 표와 6.1을 함께 갱신한다. 컬럼 정의는 12/4 SPEC 설계를 출발점으로 한다.

| 대상 | 내용 | 필요한 기능 | 담당 |
| --- | --- | --- | --- |
| `questions.match_detail` | 비교 세부 정보 JSONB | QA-01 | B |
| `question_groups.created_at` | 묶음 생성 시각 | QA-01·02 | B |
| `coupons.voided_winner_id`, `void_reason` | 호스트 무효 처리 시 기존 배정 추적 | GIFT-12 [추후 구현] | C |

- 방 잠금(advisory lock) 키는 **방 ID 하나(BIGINT)**다: `pg_advisory_xact_lock(:roomId::bigint)`. 이 서비스에서 advisory lock은 이 용도 하나만 쓴다.


---

## 7. Redis 설계

### 7.1 원칙 [확정]
1. PostgreSQL이 원본(Source of Truth)이다. 아직 DB에 저장되지 않은 채팅은 Redis에만 있을 수 있으며 일부 유실을 허용한다(ADR-005).
2. Redis는 캐시도 아니다. `maxmemory-policy noeviction`.
3. 채팅 Lua가 함께 쓰는 키는 모두 방 해시 태그 `{r}` 아래에 둔다 (나중에 Cluster로 가도 Lua 수정 불필요).
4. 판정 상태(응모자, 당첨자, 남은 자리, 마감 표시)는 Redis에 두지 않는다 (ADR-012).
5. 방 채팅 Stream을 Chat Server·Persister·AI가 각각 읽는다. Chat Server끼리는 커서와 Consumer Group을 공유하지 않으며 전파는 DB 저장 완료를 기다리지 않는다. 세 경로의 역할과 정리 조건은 7.2·16.11을 따른다.


### 7.2 키 [확정]

| Key | 자료구조 | 저장 내용 | 만료 | 예상 용량 (방 1개) |
| --- | --- | --- | --- | ---: |
| `auth:jwt:revoked:<jti>` | String | 폐기 표시 `1` | JWT 원래 만료 시각 | 방과 무관 |
| `auth:jwt:connections:<jti>` | Set | 서버별로 열린 연결의 UUID | 마지막 연결 종료 시 삭제. 잔여 키는 JWT 만료 30초 뒤 정리 | 방과 무관 |
| `room:{roomId}:seq` | String | 마지막 발급 순번 (정수) | 종료 행사 Stream 정리 뒤 7일(CHAT-10) | 1KB 미만 |
| `room:{roomId}:chat` | Stream | 전파·저장·분류가 읽는 채팅: `seq, userId, nickname, text, clientMsgId, acceptedAt` | 기존 10초 정리 주기 참고. 각 소비자의 처리 위치를 고려한 안전 범위에서 `XTRIM MINID`(16.11) | 약 8MB(원문 버스트 10초 지연 기준). Chat Server 지연을 포함해 재측정 [가정] |
| `room:{roomId}:dedup:{userId}:{clientMsgId}` | String | 처음 접수 결과 `"<seq>:<acceptedAt 마이크로초>"` | 600초 | 약 1MB |
| `room:{roomId}:ended` | String | 행사 종료 표시(`"1"`). 존재하면 채팅 Lua가 신규 접수를 거절 | 종료 시 만료 없음. CHAT-10의 안전한 정리 후 7일 | 1KB 미만 |
| `room:{roomId}:paused` | String | 복구 중 신규 채팅 접수 중지(`"1"`). Lua는 키 존재 여부만 확인하고 `TEMPORARILY_UNAVAILABLE`로 거절 | 복구 도구 `pause-room`이 만들고 `resume`이 지움(OPS-02, 16.12) | 1KB 미만 |
| `room:{roomId}:ratelimit:{userId}` | String | 행사·사용자별 고정 창 카운터 | 첫 요청부터 기본 5초 | 약 1MB |
| `room:{roomId}:lease:persister` | String | 저장 담당 워커 ID. 복구 도구가 `recovery:…`(만료 없음)로 덮어쓰면 Persister가 그 방을 맡지 못한다(16.12) | 3초, 1초마다 연장 | 1KB 미만 |
| 컨슈머 그룹 `classifier` | (Stream 내부) | 분류기 읽은 위치, 처리 중 목록 | — | — |
| **합계** | | | | 기존 약 12MB/40MB 추정에는 로그인 세션과 ticker가 포함됨. 제거 후 용량은 전체 전파 부하 테스트에서 다시 측정 [가정] |

| 경로 | 읽기 방식 | 진행 위치 |
| --- | --- | --- |
| 채팅 전파 | 방별 Stream을 각 Chat Server가 직접 `XREAD`. 정상 접수된 채팅 전체를 각 서버가 읽음 | 각 Chat Server의 방별 독립 읽기 커서. 노드 메모리에 유지하며 장애 후 읽기 위치 복구는 [추후 구현 CHAT-13] |
| 채팅 저장·선착순 판정 | 방마다 하나의 Persister가 `XREAD` | PostgreSQL `room_cursor.last_stream_id`. 저장·판정과 같은 트랜잭션에서 갱신 |
| AI 분류 | `XREADGROUP`으로 Consumer Group `classifier` 읽기 | 그룹의 `last-delivered-id` 및 PEL. DB 저장 확인·기존 `XACK` 규칙 유지 |


### 7.3 Redis Pub/Sub 적용 범위
- **로그아웃 종료 요청.** API가 폐기 기록 저장 후 열린 연결이 있으면 `auth:jwt:logout` 채널로 `jti`만 전파한다. 각 Chat은 해당 연결을 차단하고 종료 콜백에서 연결 ID를 제거한다. 구독자 수로 성공을 판단하지 않는다.
- **채팅 전파 [확정].** Redis Pub/Sub 채널을 거치지 않는다. 각 Chat Server가 방 Stream에서 직접 읽어 자체 WebSocket 구독자에게 전달한다(9.2).
- **실시간 화면 상태 동기화 [미정].** 질문 군집 갱신, 행사 시작·종료, 경품 생성·시작·마감·추첨, 당첨 결과 상태를 화면에 동기화하는 요구는 유지한다. 기존 API·Persister·추첨 Worker의 방 상태 이벤트와 Chat Server의 Redis 채널 구독 → 브라우저 STOMP 전달 구조는 Pub/Sub 채택 시의 참고안이다. Pub/Sub 사용 여부와 채널 계약은 별도 검토한다(8.3).
- **경품 카드 상태 동기화 구현 (EVT-41, PRIZE-05).** 먼저 구현한 경로를 기준으로 Pub/Sub를 쓴다. API·Persister·추첨 Worker·복구 도구가 경품 상태를 바꾼 트랜잭션이 커밋된 뒤 `RoomEventPublisher`가 Redis 채널 `qkok:room-events`에 `{"roomId": r, "event": {"type": ..., ...}}`를 보낸다. 롤백되면 보내지 않고, 전송 실패는 원래 작업을 실패시키지 않는다. 각 Chat Server의 `RoomEventRelay`가 채널을 구독해 `event`를 자기 노드의 `/topic/events/{r}` 구독자에게 그대로 전달한다. Pub/Sub는 그 순간 연결된 구독자에게만 한 번 전달하므로, 놓친 화면은 입장 응답의 `activeGiveaways`(ROOM-107)와 경품 카드 조회로 맞춘다. 질문 군집·행사 시작·종료 이벤트도 같은 발행기를 쓸 수 있다.
- DB 변경에 따른 화면 상태는 커밋 뒤 전달한다. 개인 알림은 DB 커밋 뒤 Web Push 발송기로 전달한다(9.9). 같은 호스트·참여자의 채팅 접수 응답은 8.3을 따른다. `ENTRY_RESULT(CLOSED)`의 개인 UI 전달 방식은 범위 확인 항목(9.4)이다.

### 7.4 채팅 Lua (원자 실행) [확정]
1. `GET room:{r}:dedup:<u>:<clientMsgId>` → 있으면 처음 접수 결과를 돌려주고 끝 (종료 직후의 재전송도 원래 결과를 받는다)
2. `room:{r}:ended`가 있거나 DB에서 종료를 확인했으면 `ENDED` 반환
3. `room:{r}:paused`가 있으면 `PAUSED` 반환 (도배 횟수와 순번 유지)
4. `room:{r}:ratelimit:{u}` 고정 창 카운터 증가 → 초과하면 `RATE_LIMITED` 반환
5. `INCR room:{r}:seq`
6. `XADD room:{r}:chat` (`acceptedAt` = `TIME`)
7. `SET room:{r}:dedup:{u}:{clientMsgId} "<seq>:<acceptedAt>" PX 600000` (기본 600초)

인자 순서와 반환값은 16.1을 참고한다.

### 7.5 설정 [확정]
`appendonly yes`, `appendfsync everysec`, `no-appendfsync-on-rewrite no`, `maxmemory-policy noeviction`, `maxmemory` ≈ 인스턴스 메모리의 50% (AOF 재작성 fork 여유), `/data`를 EBS에 마운트, 메모리 70% 알람.

로컬 AOF 설정은 유지한다. 운영 환경의 메모리·디스크 관측과 AOF 복원 검증은 [추후 구현 OPS-01]이다.

### 7.6 넣지 않은 것
선착순 판정 키·응모자 Sorted Set, 랜덤 명단(`chatters`, `pool`)·사용자별 `first_chat_seq`, 마감 표시(`closed`), 접속자(`online`), 웹 푸시 대기열, 지난 채팅 캐시, 초기 Kafka.

---

## 8. API

### 8.1 공통 규약 [추천]

| 항목 | 규칙 |
| --- | --- |
| 형식 | JSON (UTF-8). 시각은 ISO-8601 UTC (`2026-12-24T10:00:00.123Z`). ID는 숫자 |
| 인증 | Google OAuth 후 JWT를 발급한다. 보호 요청은 서명·만료·폐기를 확인한다. 로그아웃 재시도만 이미 폐기된 유효 기간 내 JWT를 허용한다. 별도 재발급과 Kakao [추후 구현] |
| CSRF | 로그인 쿠키를 쓰는 REST 변경 요청은 인증 후 CSRF를 검증한다. 로그인 후 `GET /api/csrf`의 토큰을 `X-XSRF-TOKEN` 헤더로 제출한다. 인증 실패는 401, CSRF 실패는 403이다. STOMP CONNECT는 같은 쿠키·헤더 계약과 WebSocket Origin 검사에 연동한다. |
| 라우팅 | Nginx 경로 규칙: `/ws` → 채팅 컨테이너. `/api/**`, `/oauth2/**`, `/login/oauth2/**`와 그 밖(웹 화면 정적 파일) → API 컨테이너. 웹 화면(SPA)은 API 컨테이너가 정적 파일로 함께 서빙한다 [추천] |
| 시각 | Redis 내부의 `acceptedAt`은 epoch 마이크로초 문자열이고, API·STOMP로 나갈 때는 ISO-8601로 바꾼다 |
| 권한 | 15장 표. 권한이 없으면 403 |
| 페이지 | 커서 방식: `?before={id 또는 seq}&limit={기본 50, 최대 100}`. 응답 `{items, nextBefore}` |
| 멱등 | 같은 요청을 다시 보내도 결과가 같아야 하는 API는 표에 "멱등" 표시. 상태가 이미 목표 상태면 200과 현재 상태를 돌려준다 |
| 오류 응답 | `{"code": "GIVEAWAY_NOT_OPEN", "message": "사람이 읽는 설명"}` + 아래 상태 코드. API 처리 범위는 [REST 공통 오류 응답 설계](../design/common-rest-error-response.md) 참조 |

**오류 코드**
| HTTP | code | 언제 |
| --- | --- | --- |
| 400 | `BAD_REQUEST` | 구체적인 입력 검증 코드가 지정되지 않은 잘못된 요청 |
| 400 | `VALIDATION_FAILED` | 필드 형식·길이 오류 (`message`에 필드 이름) |
| 401 | `UNAUTHENTICATED` | 로그인 안 함 |
| 403 | `FORBIDDEN` | 역할 권한 없음 |
| 403 | `NOT_JOINED` | 행사에 입장하지 않음 |
| 404 | `NOT_FOUND` | 요청 경로·대상 없음 또는 볼 권한 없음 (존재 여부를 숨김) |
| 405 | `METHOD_NOT_ALLOWED` | 지원하지 않는 요청 방식 |
| 409 | `INVALID_STATE` | 지금 상태에서 할 수 없는 동작 (예: `LIVE` 아닌 행사 시작, 배정된 쿠폰 삭제) |
| 409 | `ACTIVE_FIRST_COME_EXISTS` | 방에 진행 중 선착순이 이미 있음 |
| 409 | `DUPLICATE_COUPON` | 같은 입력 코드가 이미 등록됨 |
| 409 | `ACTIVE_HOSTED_EVENT` | 호스트로 있는 행사가 예정·진행 중이라 회원 탈퇴를 할 수 없음 |
| 409 | `NO_AVAILABLE_COUPON` | 배정할 수 있는 쿠폰이 없어 선착순을 시작할 수 없음 |
| 413 | `FILE_TOO_LARGE` | 쿠폰 이미지 장당 5MB 또는 요청 전체 101MB 초과 [가정] |
| 415 | `UNSUPPORTED_MEDIA_TYPE` | 지원하지 않는 요청 데이터 형식 |
| 429 | `RATE_LIMITED` | 요청 과다 |
| 500 | `INTERNAL_SERVER_ERROR` | REST 요청 처리 중 발생한 예상 밖 서버 오류 |
| 503 | `AUTH_UNAVAILABLE` | Redis에서 JWT 폐기 상태를 확인할 수 없음. 인증을 중단하고 쿠키는 유지 |
| 503 | `LOGOUT_UNAVAILABLE` | 폐기 저장 또는 전체 연결 종료 확인 실패. 기존 쿠키와 CSRF 헤더로 로그아웃 재시도 |
| 503 | `CHAT_BOUNDARY_UNAVAILABLE` | 경품 시작·마감 경계(Redis 시각·순번·Stream 위치)를 읽지 못함. 재요청 가능 |
| 503 | `DRAW_NOT_READY` | 랜덤 마감 뒤 저장 대기 중 (재시도 가능, `Retry-After`) |
| 503 | `CHAT_CLOSURE_UNAVAILABLE` | Redis에서 신규 접수 차단과 종료 경계를 확인하지 못함. 종료 재요청 가능 |
| 기존 오류 상태 | `HTTP_ERROR` | 공통 또는 기능별 응답 코드가 지정되지 않은 오류 |

서비스 JWT의 동일 출처 쿠키, API·Chat의 공통 공개키 검증 정책, 역할별 설정은 [AUTH-04 상세 설계](../design/auth-04-jwt-validation.md)를 참고한다.

### 8.2 REST 엔드포인트 (API 컨테이너)

**인증·사용자**
| 메서드 · 경로 | 권한 | 요청 | 응답 / 비고 |
| --- | --- | --- | --- |
| GET /oauth2/authorization/{google\|kakao} | 누구나 | — | Spring Security OAuth2. Google [MVP], Kakao [추후 구현]. 최초 계정의 공급자 기본 닉네임이 없으면 기본 닉네임을 부여 |
| GET /api/me | 로그인 | — | `{id, nickname, provider}` [추천 조회 경로]. 로그인 상태 복원에 필요한 응답을 재사용할 수 있음(AUTH-02). 탈퇴한 계정은 `401` |
| GET /api/csrf | 로그인 | — | `{headerName, token}`을 반환하고 호스트 전용 CSRF 쿠키를 발급한다. 응답은 캐시하지 않는다. |
| PATCH /api/me **[구현, AUTH-185]** | 로그인 + CSRF | `{nickname}` (2~20자) | `{id, nickname}`. 앞뒤 공백을 뺀 코드 포인트 2~20자이고 제어 문자가 없어야 한다. 범위 밖이면 `400 VALIDATION_FAILED`. 경로에 사용자 ID가 없어 JWT의 본인만 바꾼다(AUTH-09). 탈퇴한 계정은 `401` |
| DELETE /api/me **[구현, AUTH-185]** | 로그인 + CSRF | 본문 없음 | 회원 탈퇴. 아래 회원 탈퇴 처리. `204 No Content`, 로그인·CSRF 쿠키 삭제 |
| POST /api/logout | 로그인 + CSRF | 본문 없음 | 현재 JWT를 폐기하고 같은 JWT로 연 모든 채팅의 종료를 확인한 뒤 로그인·CSRF 쿠키를 삭제한다. `204 No Content`로 응답한다. 현재 기기의 Web Push 구독은 유지된다. 로그아웃과 연동한 구독 정리는 [추후 구현 NOTI-11]. |

**로그아웃 처리 (AUTH-03·06)**

1. `POST /api/logout`은 로그인 쿠키와 `X-XSRF-TOKEN` 헤더를 검증한다. 인증 실패는 401, CSRF 실패는 403이다. 동일 계정의 다른 JWT는 유지한다.
2. 폐기된 JWT로 보호 API와 새 채팅 연결을 요청하면 401이다. 폐기 여부를 확인할 수 없으면 보호 API는 `503 AUTH_UNAVAILABLE`을 반환하고 새 채팅 연결은 업그레이드 전에 HTTP 503으로 거절한다. 핸드셰이크 뒤 실제 연결 등록 시에도 폐기·만료 검사와 등록을 Redis에서 원자적으로 처리한다.
3. API는 종료 요청 후 50ms 간격으로 연결 목록을 최대 2초간 확인한다. 목록이 비면 두 쿠키를 `Max-Age=0`으로 지우고 `Cache-Control: no-store`로 응답한다. Redis 장애나 확인 시간 초과 시 503을 반환하며 기존 폐기 기록을 되돌리지 않는다.
4. 503이나 응답 유실 시 프런트는 보관한 CSRF 값으로 같은 요청을 다시 보낸다. JWT가 이미 폐기되면 `GET /api/csrf`도 거절된다. JWT가 만료되면 재시도를 멈추고 로그인 화면으로 이동한다.

**회원 탈퇴 처리 (AUTH-185)**

1. 사용자 행을 `FOR UPDATE`로 잠근 뒤 호스트로 있는 `SCHEDULED`·`LIVE` 행사가 있으면 `409 ACTIVE_HOSTED_EVENT`로 거절한다. 행사 생성은 같은 행을 `FOR SHARE`로 확인하므로 동시에 만든 행사도 빠지지 않고, 탈퇴한 계정의 행사 생성은 `401`이다.
2. 같은 트랜잭션에서 사용자 행을 익명화하고(6.1 users) 그 사용자의 웹 푸시 구독을 지운다. 행사·참여·채팅·질문·당첨·쿠폰·알림 행은 남긴다(18장).
3. 커밋 뒤 로그아웃 처리 1~3과 같이 현재 JWT를 폐기하고 같은 JWT로 연 채팅의 종료를 확인한다. 확인하지 못하면 `503 LOGOUT_UNAVAILABLE`이며, 이미 폐기된 JWT로 같은 요청을 다시 보내면 탈퇴한 계정에 한해 폐기와 종료 확인만 다시 한다. 폐기된 JWT로 아직 탈퇴하지 않은 계정을 탈퇴시키는 요청은 `401`이다.
4. 다른 기기에서 받은 JWT는 토큰 단위 폐기 대상이 아니므로 원래 만료(최대 15분)까지 서명 검증을 통과한다. 이 동안에도 `GET /api/me`·닉네임 수정·행사 생성은 거절된다. 사용자 단위 폐기는 Chat과 공유하는 인증 계약을 바꾸므로 [미정]이다.

**행사**
| 메서드 · 경로 | 권한 | 요청 | 응답 / 비고 |
| --- | --- | --- | --- |
| POST /api/events | 로그인 | `{title}` | `201 Created`, `{id, joinCode}`; `joinUrl`은 [추후 구현 ROOM-09]. `SCHEDULED` 상태의 행사와 호스트의 입장 기록을 같은 PostgreSQL 트랜잭션에서 생성한다. Redis 분류 그룹의 초기화 책임과 실행 시점은 QA-12와 연동해 확정한다. [ROOM-01 상세 설계](../design/room-01-event-creation.md) |
| GET /api/events/by-code/{joinCode} | 누구나 | — | `{id, title, status}` (입장 화면용) |
| GET /api/events/{id} | 기존 참여자 | — | `200 OK`, `{id, title, status, myRole, activeGiveaways}`. `ENDED` 행사도 입장 기록이 있는 사용자만 이 경로에서 조회할 수 있다. 미입장 사용자는 `403 NOT_JOINED`. 활성 경품은 입장 응답과 같은 기준으로 복원한다. |
| GET /api/me/events | 로그인 | — | `200 OK`, `[{id, title, status, myRole, joinedAt}]`. 본인이 입장한 행사(직접 연 행사 포함, `myRole`이 `HOST`)를 최근 입장 순(같으면 행사 ID 내림차순)으로 최대 50개. 종료된 행사도 포함하며, 화면은 각 행사의 `GET /api/events/{id}`와 현황판으로 이어진다. 진행 중인 행사는 기존 입장 기록으로 코드를 다시 입력하지 않고 각자의 역할에 맞는 화면을 연다. 없으면 빈 배열. 비로그인 `401`. 50개를 넘는 이력의 페이지 나누기는 [추후 구현]. 조회 인덱스는 V16(6.5) |
| **[추후 구현 ROOM-07]** PATCH /api/events/{id} | 호스트 | `{title}` | |
| POST /api/events/{id}/start | 호스트 | — | `200 OK`, `{id, status, startedAt}`. `SCHEDULED`에서 `LIVE`로 바꿀 때만 서버의 시작 시각을 기록한다. 이미 `LIVE`이면 기존 시작 시각을 반환하고 `ENDED`이면 `409 INVALID_STATE`를 반환한다. |
| POST /api/events/{id}/end | 호스트 | 본문 없음 | `200 OK`, `{id, status: "ENDED", endedAt}`. 채팅 접수를 차단하고 종료 경계·시각, 진행 중인 답변 자동 완료와 준비·진행 경품 취소를 함께 확정한다. 종료 재요청에는 최초 결과를 반환한다. 상세 규칙은 16.11을 따른다. |
| POST /api/events/{id}/join | 로그인 | — | `200 OK`, `{id, title, status, myRole, activeGiveaways}`. `SCHEDULED`·`LIVE` 행사에 입장한다. 반복 요청은 최초 입장 시각을 유지한다. 두 응답의 `activeGiveaways`는 LIVE 행사에서만 같은 행사의 SCHEDULED·OPEN 경품을 ID순으로 제공하며 없으면 빈 배열이다. 항목은 `{id, type, prizeName, capacity, effectiveCapacity, winnerCount, status, opensAt}`이다. 열린 선착순의 effectiveCapacity는 설정 정원과 (당첨 수 + 만료되지 않은 AVAILABLE 쿠폰 수) 중 작은 값이며 나머지는 설정 정원이다. 공개 코드 조회에는 포함하지 않는다. `ENDED` 행사는 입장 기록에 관계없이 `409 INVALID_STATE`를 반환한다. |
| **[추후 구현 · 50건 초과 이력 탐색]** GET /api/events/{id}/messages | 해당 행사 호스트·참여자 | 과거로: `?before={seq}&limit=50` / 앞으로: `?afterSeq={seq}&limit=100` | 둘 다 `seq` 오름차순 `{items:[{seq, userId, nickname, text, acceptedAt}], nextBefore, nextAfter}`. 아무 커서도 없으면 최신 50건. 현재 복원은 8.3의 개인 구독 승인 응답을 사용한다 |

**질문 (호스트 화면)**
| 메서드 · 경로 | 권한 | 요청 | 응답 / 비고 |
| --- | --- | --- | --- |
| GET /api/events/{id}/question-groups | 해당 행사 호스트 | `?status=OPEN,ANSWERING` (생략 시 `OPEN,ANSWERING`). 쉼표로 구분한 `OPEN`, `ANSWERING`, `ANSWERED`, `EXCLUDED`를 받는다. 빈 값·잘못된 상태는 400 | `[{groupId, representativeText, askerCount, status, questionCount}]`. 질문자 수 내림차순, 동률이면 묶음 ID 오름차순. 질문 건수에는 제외된 질문을 세지 않는다. 일치하는 묶음이 없으면 빈 배열을 반환한다. |
| **[추후 구현 QA-06]** GET /api/question-groups/{id}/questions | 호스트 | — | 원본 질문 목록 `[{questionId, text, nickname, similarity, source, joinedAt}]` |
| GET /api/events/{id}/questions/ungrouped | 호스트 | — | 묶이지 않은 질문(`PENDING_EMBED`, `FAILED`) |
| GET /api/events/{id}/questions/unverified | 호스트 | — | LLM 실패 후보(`UNVERIFIED`), LLM 장애 시 `CANDIDATE` 포함 |
| **[추후 구현 QA-20]** POST /api/questions/{id}/verify | 호스트 | `{isQuestion: true\|false}` | `UNVERIFIED → PENDING_EMBED / REJECTED`. 판별 실패 대응 원문 보존, 적용 범위 [범위 확인] |
| POST /api/question-groups/{id}/answer-start | 호스트 | 본문 없음 | LIVE 행사에서 다른 묶음의 답변을 시작하면 이전 답변을 자동 완료하고 새 묶음의 시작 알림을 기록한다. 답변 중이면 최초 시작 시각을 반환한다. 완료된 묶음은 409다. |
| POST /api/question-groups/{id}/answer-end | 호스트 | 본문 없음 | 해당 묶음을 수동 완료한다. 자동 또는 수동으로 이미 완료했다면 행사 종료 후에도 최초 완료 결과를 반환한다. |
| POST /api/question-groups/{id}/answer-drafts | 호스트 | `{instruction?}`(0~300자) | LIVE 행사의 대기 또는 답변 중 묶음에서 대표 질문과 호스트 지시문으로 AI 답변 초안을 만든다(교육 과정 F1310). 질문, 행사 제목, 지시문은 마스킹 후 GMS로 보내고, 마스킹한 지시문과 초안을 MySQL에 남긴다. 응답 `{draftId, draft, saved, createdAt}`. 기록 저장에 실패하면 `saved=false`, `draftId=null`로 초안만 돌려준다. 오류: 400 `VALIDATION_FAILED`, 403, 404, 409 `INVALID_STATE`, 503 `AI_BUSY`/`AI_UNAVAILABLE`, 504 `AI_TIMEOUT` |

두 요청의 성공 응답은 `200 {groupId, status, startedAt, endedAt}`이다. 진행 중에는 `ANSWERING`과 종료 시각 `null`, 완료 시에는 `ANSWERED`와 실제 종료 시각을 반환한다. JWT·CSRF를 검증한다. 타인에게 403, 없는 묶음에 404, 허용되지 않는 전이에 409를 반환한다. 완료 알림은 없고 텍스트 답변은 추후 QA-19에서 지원한다.

군집과 이미 편입된 질문의 수동 수정·제외·복원 경로는 제외한다. 실패 후보와 미분류 상태는 호스트 질문 목록의 읽기 전용 영역으로 제공한다. 두 경로는 `[{questionId, text, stage, askedAt}]`를 반환한다. 채팅 수신 시각 내림차순, 동률이면 질문 ID 내림차순이다. 삭제된 채팅과 제외·편입된 질문은 숨긴다. 결과가 없으면 빈 배열, 호스트가 아니면 403, 없는 행사는 404를 반환한다.

`unverified`는 판별이 끝내 실패한 `UNVERIFIED`와 외부 호출 일시 오류·응답 형식 오류(`TRANSIENT`, `RESPONSE_FORMAT`)가 기록된 재시도 단계의 `CANDIDATE`를 구분한다. 개별 질문의 실패 기록을 기준으로 하며, 첫 판별 대기나 워커 작업권 만료만으로 후보를 공개하지 않는다. `ungrouped`는 질문으로 확정된 뒤의 임베딩 대기와 실패만 보여 준다. `UNVERIFIED` 수동 판정은 [추후 구현 QA-20].

**질문 (참여자)**
| 메서드 · 경로 | 권한 | 요청 | 응답 / 비고 |
| --- | --- | --- | --- |
| GET /api/me/questions | 입장 기록이 있는 본인(호스트 포함) | `?eventId=` 필수 | `[{questionId, text, groupId, representativeText, groupStatus, askedAt}]`. 본인이 작성한 질문만 채팅 수신 시각 내림차순, 동률이면 질문 ID 내림차순으로 반환한다. |

내 질문은 종료 후에도 조회할 수 있다. 없는 행사는 404, 미입장 사용자는 `403 NOT_JOINED`, 조회할 질문이 없으면 빈 배열을 반환한다. 삭제된 채팅과 제외된 질문·묶음, 판별 전·거절·미검증 후보(`CANDIDATE`, `REJECTED`, `UNVERIFIED`)는 숨긴다.

- 질문으로 확정됐지만 아직 묶이지 않은 `PENDING_EMBED`·`FAILED`는 `groupId`·`representativeText`·`groupStatus`가 모두 `null`이다.
- `GROUPED`는 같은 행사의 대표 질문과 조회 시점의 묶음 상태(`OPEN`, `ANSWERING`, `ANSWERED`)를 반환한다. 답변 도중 편입된 경우에도 `ANSWERING`을 볼 수 있다. 묶음에 속한 다른 사용자의 개별 질문 목록은 제공하지 않는다.

**경품**
| 메서드 · 경로 | 권한 | 요청 | 응답 / 비고 |
| --- | --- | --- | --- |
| POST /api/events/{id}/giveaways | 호스트 | `{type, prizeName, capacity}`. `prizeName`은 앞뒤 공백을 뺀 1~100자, `capacity`는 1 이상 | `201 {id, status}`. 선착순은 `SCHEDULED`(시작 전 준비, `opensAt` 없음), 랜덤은 `OPEN`. 행사 행을 `FOR SHARE`로 잠가 `LIVE`를 확인한 뒤 만들어 행사 종료와 순서를 맞춘다. 입력 오류 `400 VALIDATION_FAILED`, 행사 없음 404, 호스트가 아니면 403, `LIVE`가 아니면 `409 INVALID_STATE`, 선착순을 만들 때 이미 준비 중이거나 열린 선착순이 있으면 `409 ACTIVE_FIRST_COME_EXISTS`(부분 UNIQUE 인덱스로 동시 요청도 한 건만 생성). 랜덤은 행사당 여러 개를 만들 수 있고 선착순과도 함께 둘 수 있다. `type`이 `FIRST_COME`·`RANDOM`이 아니면 400. 커밋 뒤 `GIVEAWAY_ANNOUNCED` 방 화면 상태 제공(중계 방식은 7.3 검토) |
| POST /api/giveaways/{id}/start | 호스트 | — | `200 {id, status: "OPEN", opensAt}`. 행사 행 `FOR SHARE` → 경품 행 `FOR UPDATE` 순서로 잠그고, 유효 재고가 0이면 `409 NO_AVAILABLE_COUPON`. 재고가 있으면 Lua 하나로 Redis `TIME`(채팅 접수와 같은 시계)과 같은 순간의 채팅 순번을 읽어 `opens_at`·`opens_seq`(V14)로 기록하고 `OPEN`으로 바꾼다. 당첨 상한은 별도로 저장하지 않고 판정마다 `min(정원 − 당첨 수, 유효 재고)`로 계산한다(6.1, 진행 중 쿠폰 추가·삭제 차단). 이미 `OPEN`이면 저장된 경계를 그대로 반환한다. 호스트 아님 403, 경품 없음 404, `LIVE`가 아닌 행사·선착순이 아닌 경품·끝난 경품 `409 INVALID_STATE`, Redis 실패 `503 CHAT_BOUNDARY_UNAVAILABLE` |
| GET /api/events/{id}/giveaways | 호스트·입장한 참여자 | — | `[{id, type, prizeName, capacity, effectiveCapacity, winnerCount, status, availableCoupons, opensAt}]`, 경품 ID 순. `effectiveCapacity`는 선착순 시작 뒤 `min(정원, 당첨 수 + 유효 재고)`, 랜덤 추첨 뒤 실제 당첨 수, 그 전에는 null. `availableCoupons`·`opensAt`은 호스트에게만 주고 참여자에게는 null. 미입장 `403 NOT_JOINED`, 행사 없음 404. 별도 페이지는 두지 않는다. 실시간 갱신(PRIZE-05)은 7.3 결정 뒤 연결 |
| **[추후 구현 PRIZE-06]** POST /api/giveaways/{id}/cancel | 호스트 | — | `SCHEDULED/OPEN → CANCELLED`. 이미 확정된 당첨은 유지 |
| POST /api/giveaways/{id}/close | 호스트 | — | `200 {id, status, cutoffSeq}`. 랜덤 마감: 행사 행 `FOR SHARE` → 경품 행 `FOR UPDATE`로 잠근 뒤 Redis Lua 하나로 현재 순번과 Stream 마지막 발급 ID를 읽어 `cutoff_seq`, `cutoff_stream_id`(V14)로 기록하고 `CLOSED`. 이후 Worker가 추첨을 자동 진행 (16.4). 이미 `CLOSED`·`DRAWN`이면 같은 경계를 반환(멱등). 호스트 아님 403, 랜덤이 아니거나 취소된 경품 `409 INVALID_STATE`, Redis 실패 503 |
| **[추후 구현 PRIZE-13]** POST /api/giveaways/{id}/draw | 호스트 | — | 추첨 스캐너를 기다리지 않고 바로 한 번 시도. 저장 대기 중이면 503 `DRAW_NOT_READY`. 행사 종료 뒤에도 `CLOSED` 랜덤이면 가능. 멱등 |

**기프티콘**
| 메서드 · 경로 | 권한 | 요청 | 응답 / 비고 |
| --- | --- | --- | --- |
| POST /api/giveaways/{id}/coupons | 호스트 | `multipart/form-data`: 같은 이름을 반복하는 `files`(PNG/JPEG, 각 5MB 이하 [가정])와 `codes`. n번째 파일과 n번째 코드가 짝이고, 한 요청에 1~20장 [가정]. `expiresAt?`(ISO-8601, 현재보다 뒤) | `201 {created:[{couponId}], duplicates:[{fileName}]}`. 이미 등록됐거나 요청 안에서 겹치는 코드는 `duplicates`로 돌려주고, 모두 중복이면 `409 DUPLICATE_COUPON`. PNG·JPEG가 아니거나 열 수 없는 이미지는 `415`, 5MB 초과는 `413 FILE_TOO_LARGE`, 개수·코드·만료일 오류는 `400 VALIDATION_FAILED`. 이미지와 코드 필수, 코드는 SHA-256 및 UNIQUE. 이미지는 서명 확인 뒤 실제 디코딩까지 확인한다(가로·세로 10,000px, 4천만 화소 이하). 키를 삭제 예정(6.5 V5)에 넣고 S3에 올린 뒤, 경품 행 잠금 아래 상태를 재확인하고 INSERT하면서 키를 삭제 예정에서 뺀다. DB에 남지 않은 객체는 삭제 예정을 거쳐 지운다. 호스트가 아니면 `403 FORBIDDEN`, 진행 중 선착순이면 `409 INVALID_STATE`. 등록 요청에서 대기 당첨자 배정(`win_rank` 순, 큰 작업은 분할)은 [추후 구현 GIFT-06·07] |
| GET /api/giveaways/{id}/coupons | 호스트 | — | `{availableCount, coupons:[{couponId, status, assignedTo, expiresAt}]}`. 목록과 재고 수는 한 SQL로 같은 시점에 읽는다. `availableCount`는 미배정이고 만료되지 않은 쿠폰 수, `assignedTo`는 3.3 규칙으로 마스킹한 당첨자 닉네임(미배정이면 null). `thumbnailUrl`은 [추후 구현 GIFT-16] |
| **[추후 구현 GIFT-11]** PATCH /api/coupons/{id} | 호스트 | `multipart`: `file?`, `expiresAt?` | `AVAILABLE`일 때만. 아니면 409 |
| DELETE /api/coupons/{id} | 호스트 | — | `204`. 경품 행 → 쿠폰 행 순서로 잠그고 `AVAILABLE`을 확인해 행을 지우며, 같은 트랜잭션에서 이미지 키를 삭제 예정에 넣는다. 커밋 뒤 바로 객체를 지워 보고, 실패하면 Worker가 다시 시도한다. 배정된 쿠폰과 진행 중 선착순의 쿠폰은 `409 INVALID_STATE`. 없으면 `404`, 호스트가 아니면 `403` |
| **[추후 구현 GIFT-12]** POST /api/coupons/{id}/void | 호스트 | `{reason}` | `AVAILABLE/ASSIGNED → VOID`. 당첨자가 있었으면 `COUPON_PENDING`으로 돌리고 즉시 재배정 시도. `CLAIMED`면 409 |
| **[추후 구현 GIFT-07]** POST /api/giveaways/{id}/coupons/reassign | 호스트 | — | 대기 당첨자 재배정 (16.5). 멱등. `{assigned, stillPending}` |

**당첨자 (참여자)**
| 메서드 · 경로 | 권한 | 요청 | 응답 / 비고 |
| --- | --- | --- | --- |
| GET /api/me/wins | 로그인 | `?eventId=` (없으면 전체) | `[{winnerId, eventTitle, prizeName, winRank, status, couponExpiresAt}]`. 본인 당첨만 최근 순 |
| GET /api/me/wins/{winnerId}/coupon | 당첨자 본인 | — | `{imageUrl, expiresAt}`(`expiresAt`은 쿠폰 사용 기한). S3 서명 URL은 60초 만료 [추천], `Cache-Control: no-store`. 타인 또는 없는 당첨은 `404`. `COUPON_PENDING`이거나 보관 기한이 지나 이미지가 없으면 `409 INVALID_STATE` |
| POST /api/me/wins/{winnerId}/claim | 당첨자 본인 | — | `ASSIGNED → CLAIMED`, `claimed_at`. 멱등: 이미 수령했으면 처음 수령 시각을 반환. 응답 `200 {winnerId, status, claimedAt}`. 본인 당첨이 아니거나 없으면 `404 NOT_FOUND`, 쿠폰 미배정(`COUPON_PENDING`)이면 `409 INVALID_STATE` |
| **[추후 구현 GIFT-15]** POST /api/me/wins/{winnerId}/report | 당첨자 본인 | `{reason}` | 사용 불가 신고 [미정: 처리 흐름] |

**현황판·알림·푸시**
| 메서드 · 경로 | 권한 | 요청 | 응답 / 비고 |
| --- | --- | --- | --- |
| GET /api/events/{id}/board | 해당 행사 호스트·입장한 참여자 | — | `{giveaways:[{giveawayId, prizeName, type, status, winners:[{maskedNickname, deliveryStatus, claimStatus}]}]}`, 경품 ID 순·당첨 순위 순. 당첨자가 없는 경품도 포함. `deliveryStatus`는 `DELIVERED`(지급 대기 `PENDING`은 추후), `claimStatus`는 `CLAIMED`·`UNCLAIMED`. 쿠폰 코드·이미지·사용자 ID는 주지 않는다. 행사 종료 뒤에도 조회 가능. 미입장 `403 NOT_JOINED`, 없는 행사 404. 입장 권한은 매 요청 확인하고 내용은 방별 1초 캐시(9.10). `claimRate`는 [추후 구현 RES-03] |
| GET /api/me/notifications | 로그인 | `?before=&limit=` | 본인 `{items:[{id, type, payload, createdAt}], nextBefore}` 최신순. **[구현, NOTI-03]** `created_at` 내림차순, 같으면 ID 내림차순(`created_at`은 트랜잭션 시작 시각이라 ID 순서와 다를 수 있음). `before`는 이전 응답의 `nextBefore`(그 알림보다 오래된 알림, 다른 사용자 알림 ID면 빈 목록). 기존 `idx_notifications_user`를 사용(첫 쪽과 다음 쪽 쿼리를 나눠 공통 실행 계획에서도 생성 시각 범위를 인덱스 조건으로 씀), 항목에 `eventId`를 함께 준다(`notifications.event_id`, payload가 없는 V7 이전 알림도 행사 화면으로 이동 가능). payload가 기록되지 않았으면 `{}`, `limit` 기본 20 최대 50(범위 밖 400). 마지막 쪽이면 `nextBefore`는 null. `payload`는 기록된 JSON 객체 그대로, `createdAt`은 ISO-8601. 앱에서 3종 발생 시각과 대상 화면을 확인. Push 미구독·기기 미표시와 무관. `readAt`은 [추후 구현 NOTI-12] |
| **[추후 구현 NOTI-12]** POST /api/me/notifications/{id}/read | 로그인 | — | `read_at` 기록 |
| GET /api/push/vapid-public-key | 누구나 | — | `{publicKey}` |
| POST /api/push/subscriptions | 로그인 | `{endpoint, keys:{p256dh, auth}}` | `endpoint` 기준 UPSERT |
| **[추후 구현 NOTI-02]** DELETE /api/push/subscriptions | 로그인 | `{endpoint}` | 삭제 |

12/1 이전 설계의 `GET /api/giveaways/{id}/proof`(drand 검증 자료)는 제거했다.

### 8.3 WebSocket (STOMP, 채팅 컨테이너) [추천]

**연결**
- 엔드포인트 `wss://{host}/ws`(순수 WebSocket, SockJS 없음). JWT로 신원을 확인하고 Principal(`userId`)을 부여한다. 비인증 연결을 허용하지 않는다.
- JWT는 **WebSocket 업그레이드 요청의 로그인 쿠키**로만 받는다(AUTH-04). STOMP 헤더나 쿼리의 JWT는 인증에 쓰지 않는다. 검증된 사용자를 연결의 Principal로 고정하며 연결이 끝날 때까지 바뀌지 않는다.
- 업그레이드 요청의 `Origin`이 배포 설정(`qkok.chat.allowed-origins`)과 정확히 같을 때만 연결한다. `Origin`이 없어도 거절한다(브라우저 전용 연결). 설정이 비었거나 `*`면 Chat 서버가 시작하지 않는다.
- 연결 실패 응답: 쿠키 없음, 중복, 위조, 만료는 HTTP 401, 출처 불일치나 `Origin` 없음은 HTTP 403, 본문 없음. 브라우저 JS는 이 둘을 구분할 수 없으므로(onclose 1006) 클라이언트는 연결 실패 시 `GET /api/me`로 로그인 상태를 확인한다.
- 연결 뒤 JWT 만료: 서버가 5초마다 열린 연결을 검사해 만료된 연결을 WebSocket 종료 코드 `4401`(이유 `SESSION_EXPIRED`)로 끊는다. 검사 전까지는 송수신이 가능하다. 클라이언트는 4401을 받으면 `/api/me`로 확인하고 다시 로그인한 뒤 재연결한다.
- CHAT-05의 인증과 위 종료 처리는 MVP에 포함한다. 만료 정리 지연 개선과 실패 응답 본문 검증 보강은 [추후 구현]이다. 401·403과 빈 본문 계약은 유지한다.
- AUTH-07 · 로그인 확인 후 업그레이드에서 `__Host-qkok-csrf` 쿠키가 없거나 비어 있거나 중복되면 HTTP 403이다. 브라우저는 연결 전에 `GET /api/csrf` 응답의 token을 받아 STOMP `CONNECT` 또는 `STOMP` 프레임에 `X-XSRF-TOKEN` 헤더 하나로 제출한다. 쿠키와 불일치·누락·중복 또는 검증 전 송신·구독은 ERROR로 거절하고 연결을 닫는다. 재연결 시에도 검증한다.
- 로그아웃 시 같은 JWT의 모든 연결을 `4401 LOGGED_OUT`으로, 만료 시 `4401 SESSION_EXPIRED`로 종료한다. 클라이언트는 같은 JWT로 자동 재접속하지 않는다. Chat은 5초 간격으로 폐기 상태를 묶어서 확인해 누락된 통지를 보완한다. 확인이 불가능하면 해당 연결을 차단하고 종료한다.
- STOMP 하트비트 10초/10초. Nginx의 연결 유휴 타임아웃은 60초 이상을 원문 기준으로 검토 [추천].
- `SUBSCRIBE /topic/events/{id}`는 그 행사에 입장(`chat_room_participants`)한 사용자만 허용 (인바운드 채널 인터셉터에서 확인). 구독할 때 한 번 DB로 확인하고, 승인한 방은 그 연결에 기록한다.
- `SEND /app/events/{id}/chat`은 같은 연결에서 그 방의 구독이 승인된 경우만 허용한다(전송마다 DB를 다시 보지 않는다). 구독 주소는 `/topic/events/{id}`와 `/user/queue/events`만, SEND 주소는 `/app/events/{id}/chat`만 받고 그 밖의 주소는 거절한다.
- 권한 거절은 STOMP `ERROR`를 보내고 연결을 끊는다. 클라이언트는 입장 API가 성공한 뒤에 구독하고, 권한 오류로 끊긴 구독은 자동으로 다시 시도하지 않는다.

**보내기 (클라이언트 → 서버)**
| 목적지 | 본문 | 처리 |
| --- | --- | --- |
| `/app/events/{id}/chat` | `{"clientMsgId": "UUID", "text": "1~500자(유니코드 코드포인트 기준)"}` | 채팅 Lua 실행 → 같은 노드가 `/user/queue/events`로 바로 응답 |

**받기: 방 전체 `/topic/events/{id}`**
| `type` | 본문 | 보내는 곳 |
| --- | --- | --- |
| 전체 채팅 배치 | `{type:"CHAT_BATCH", roomId, items:[{seq, userId, nickname, text, acceptedAt}]}`. 100ms마다 방별로 최대 500건씩 묶어 전달하고, 남은 채팅은 다음 묶음으로 이어서 보낸다. `acceptedAt`은 ISO-8601 | 각 Chat Server의 Stream `XREAD` → 자체 방 구독 WebSocket(STOMP)(9.2, 16.10) |
| `GIVEAWAY_ANNOUNCED` | `{giveawayId, giveawayType, prizeName, capacity, opensAt, status}` | API(경품 생성 뒤, 선착순 `SCHEDULED`·랜덤 `OPEN`, `opensAt` null), 복구 도구(대체 경품) |
| `GIVEAWAY_OPENED` | `{giveawayId, opensAt, status: "OPEN"}` | API(선착순 시작 뒤 실제 시작 시각) |
| `GIVEAWAY_CLOSED` | `{giveawayId, winnerCount, status: "CLOSED"}` | Persister (선착순 마감), API (랜덤 마감, 추첨 전이라 0), 복구 도구(진행 중 선착순 종료). 행사 종료에 따른 취소는 `EVENT_ENDED`로 갈음 |
| `GIVEAWAY_DRAWN` | `{giveawayId, winnerCount, status: "DRAWN"}` | Worker(랜덤 추첨 완료) → 화면이 현황판을 다시 읽음 |
| `GIVEAWAY_REOPENED` | `{giveawayId, status: "OPEN"}` | 복구 도구(장애 뒤 랜덤 마감 무효, 16.12) |
| `EVENT_ENDED` | `{}` | API |

표의 방 UI 이벤트는 기존 화면 계약이다. 경품 이벤트는 7.3의 Pub/Sub 경로로 구현했다(EVT-41). 모든 경품 이벤트에 바뀐 뒤의 `status`를 담아 노드 사이에서 순서가 바뀌어 도착해도 화면이 상태로 판단한다. 상태가 바뀌지 않은 재요청(이미 시작·마감)은 보내지 않는다.


**받기: 채팅 접수 응답(`/user/queue/events`, 동일 노드)**
| `type` | 본문 | 보내는 곳 |
| --- | --- | --- |
| `ROOM_JOINED` | `{type, roomId, fromSeq, recent:[{seq, userId, nickname, text, acceptedAt, ownClientMsgId}]}`. 방과 개인 결과 구독이 모두 등록된 세션에만 보낸다. 진행 중인 행사에서 경계 순번 이하 최근 50건을 오름차순으로 제공한다. 전송 ID는 본인 행에만 있고 타인 행은 null이다. | 채팅 노드 |
| `ROOM_JOIN_FAILED` | `{type, roomId}`. 경계 또는 최근 이력 조회에 실패했을 때 그 연결에만 보낸다. 클라이언트는 그 방 구독을 해지한 뒤 다시 구독한다 | 채팅 노드 |
| `CHAT_ACCEPTED` | `{type, clientMsgId, seq, acceptedAt}`. 본문 JSON에 `type`을 함께 담는다(예: `{"type":"CHAT_ACCEPTED","clientMsgId":"…","seq":1,"acceptedAt":"2026-12-20T01:02:03.123456Z"}`) | 채팅 노드 (Lua 결과, Pub/Sub 거치지 않음) |
| `CHAT_REJECTED` | `{type, clientMsgId, reason, retryAfterSeconds?}` (`RATE_LIMITED`일 때 남은 초, `EVENT_NOT_LIVE`, `TOO_LONG`, `INVALID_REQUEST`(빈 본문, NUL 포함, `clientMsgId`가 UUID 형식이 아님), `NOT_JOINED`, `TEMPORARILY_UNAVAILABLE`). 본문 JSON 자체가 깨져 `clientMsgId`를 알 수 없으면 응답하지 않는다. 승인하지 않은 방으로의 SEND는 `NOT_JOINED` 응답 대신 연결 단계의 권한 거절(STOMP `ERROR` 후 연결 종료)로 처리한다 | 채팅 노드 |
[추후 구현 PRIZE-12] 개인 `ENTRY_RESULT {giveawayId, result: "CLOSED"}`는 9.4의 개인 화면 결과 계약으로 보존한다. MVP는 방 마감 상태와 본인 당첨 조회를 사용한다. 이 후속 계약은 Web Push 유형을 추가하지 않으며 전달 방식은 미정이다.

**알림 종류별 내용** (DB `notifications.payload`는 내역 문구와 푸시 문구의 재료)
| `type` | payload | 웹 푸시 |
| --- | --- | --- |
| `WON` | `{eventId, eventTitle, giveawayId, prizeName, winRank, winnerId}` | 제목 "당첨됐어요", 본문 "{prizeName} 당첨! 눌러서 확인하세요", 링크 내 당첨 |
| `ANSWER_STARTED` | `{eventId, eventTitle, groupId, representativeText}` | 제목 "질문에 답변을 시작해요", 본문 "내 질문에 답변을 시작했어요. 눌러서 확인하세요"(대표 질문은 사용자 원문이라 개인정보가 있을 수 있어 넣지 않음), 링크 행사 화면 |
| `COUPON_ASSIGNED` | `{eventId, giveawayId, winnerId, prizeName}` | 제목 "기프티콘이 지급됐어요", 본문 "내 당첨에서 확인하세요", 링크 내 당첨. 문구 [추천] |

- 수신자별 알림 ID·내용을 분리한다. 푸시에는 쿠폰 이미지·코드 및 개인정보를 담지 않는다. 대표 질문에서 식별 정보가 검출되면 푸시용 문구에서 마스킹하는 방식은 구현 검토다. 기기 알림의 링크는 서버가 보내는 URL이다. 알림 클릭 시 이동은 [추후 구현 NOTI-05]이다.

---

## 9. 핵심 흐름

### 9.0 입장과 연결 (클라이언트 동작 포함) [추천]
**MVP**
```text
① 참여 코드 입력 → GET /api/events/by-code/{joinCode}
② Google 로그인 → JWT로 인증
③ 준비·진행 중 행사 → POST /api/events/{id}/join → 참여자 행 커밋, 행사 상태와 역할 확인
④ WebSocket 연결 /ws → 방 구독 승인과 내 접수 응답 채널 구독
⑤ 승인 응답의 최근 채팅을 표시하고 기준 순번 이후 채팅은 실시간 묶음으로 이어서 표시
⑥ 앱 알림 목록을 열면 본인 알림 조회; 경품 상태는 기존 화면에서 확인
⑦ 선택적으로 브라우저 Web Push 권한 요청 → POST /api/push/subscriptions
```

| 규칙 | 구현 기준 |
| --- | --- |
| 입장 기록을 채팅보다 먼저 커밋 | 입장 트랜잭션에서 행사의 상태를 공유 행 잠금(`FOR SHARE`) 아래 확인하고 참여자를 저장한다. 같은 행사의 입장을 병행할 수 있으며 행사 종료와 신규 입장의 순서는 행 잠금으로 보호한다. |
| 입장 멱등성과 역할 | 참여자 PK `(chat_room_id, user_id)`로 중복을 막고 기존 `joined_at`을 유지한다. 행사 호스트 ID와 본인 ID를 비교해 `HOST` 또는 `PARTICIPANT`를 반환한다. |
| 종료 행사 조회 | 참여 코드로 확인한 상태가 `ENDED`이거나 입장 요청에 `409 INVALID_STATE`가 반환되면 로그인한 사용자의 `GET /api/events/{id}`로 행사 상태와 역할을 확인한다. 입장 기록이 있으면 종료 행사 정보를 표시하고, `403 NOT_JOINED`이면 접근을 막는다. 종료 행사 조회에서는 WebSocket으로 채팅을 구독하지 않는다. |
| 구독 승인 경계 | 경계 이하 순번은 개인 이력으로만 복원한다. 다시 입장하면 새 경계를 적용한다. |
| [CHAT-12] 화면 채팅 정렬과 중복 제거 | 최근 이력, 실시간 전파, 내 `CHAT_ACCEPTED`가 겹쳐도 순번별 한 번만 표시 |
| [CHAT-12] 내가 보낸 채팅 | `CHAT_ACCEPTED`를 받으면 입장 기준을 지키면서 즉시 표시 |

전송 응답을 놓쳐도 복원된 본인 채팅의 `ownClientMsgId`와 일치하는 대기 항목을 정리한다. 같은 문장을 보낸 다른 탭의 전송과 구별한다.

**채팅 보내기 (클라이언트)**
1. 전송마다 새 `clientMsgId`(UUID)를 사용한다.
2. 3초 안에 `CHAT_ACCEPTED`/`CHAT_REJECTED`가 없으면 **같은 `clientMsgId`로** 최대 60초까지 재전송한다(1초, 2초, 4초 … 간격, 초기 설계안). 서버는 한 번만 접수한다.
3. `RATE_LIMITED`는 남은 시간을 표시하고 자동 재전송하지 않는다.

**재구독과 최근 채팅 복원(CHAT-04·12·14)**
1. 진행 중인 행사에 처음 입장하거나 새로고침·재입장하면 최근 50건까지 보여 준다. 이전 대화와 실시간 채팅 사이에 구분선을 둔다.
2. 재연결할 때는 기존 대화에 새 구독의 최근 이력을 순번으로 합친다. 예전 화면에 없는 중간 순번도 채우며 확정 채팅은 최대 300건을 유지한다.
3. 공백이 50건을 넘으면 최신 50건만 보충한다. 전체 공백을 따라가는 페이지 조회와 재시도 정책 고도화(CHAT-03)는 후속 범위다.

**후속 설계안** · 장기 단절 시 재시도 간격은 0.5초 × 2ⁿ(최대 30초) × 무작위 0.5~1.5로 분산하는 안을 검토한다. `afterSeq`와 `nextAfter`로 누락을 이어 받고 공백이 매우 클 때(예시 500건 이상)는 최신 50건과 과거 더 보기를 제공하는 안이다.

**알림 받기**
- 앱의 본인 알림 내역은 구독 여부와 별개다. 목록을 열거나 열린 상태에서 다시 접속하면 서버에서 최신순으로 조회한다. 읽음 상태 전이는 추후 구현이다.
- 기기 Web Push는 서비스 워커에서 받는다. 같은 `notificationId`는 표시 한 건으로 합치며 `tag = notificationId`를 쓸 수 있다.

### 9.1 채팅 접수
```
브라우저 → 채팅 컨테이너 → Redis 채팅 Lua (중복 확인 → 종료 확인 → 복구 중지 확인 → 도배 제한 → 순번 → XADD → 중복 키)
        ← CHAT_ACCEPTED {type, clientMsgId, seq, acceptedAt} 또는 CHAT_REJECTED
```
- 응답을 못 받은 클라이언트는 같은 `clientMsgId`로 60초 안에서 재전송한다. 서버는 한 번만 접수한다.
- 이 순간 정해진 `seq`와 `acceptedAt`이 선착순·랜덤의 기준이다. 저장 시각은 쓰지 않는다.

### 9.2 화면 표시 (전체 채팅 배치 전파) [확정]
```text
참여자 → Chat Server (Redis Lua 접수) → 방 Redis Stream (XADD)
       → 각 Chat Server의 독립 XREAD → 채팅 묶음 생성
       → 각 서버에 연결된 해당 방의 WebSocket 구독자
```
- 각 Chat Server가 방별 읽기 커서를 독립적으로 관리한다. Redis Pub/Sub과 공유 Consumer Group을 사용하지 않고, Persister의 DB 저장 완료를 기다리지 않는다.
- 모든 정상 접수 채팅을 Stream에서 읽어 묶음으로 전송한다. 화면은 `CHAT_BATCH`에서 `seq > fromSeq`만 반영하고 경계까지의 이력은 `ROOM_JOINED.recent`로 복원한다(16.10).
- 전송 주기·최대 크기, 장애 후 커서 복구 [추후 구현 CHAT-13], 안전한 Stream 정리, 느린 노드·클라이언트의 역압(Backpressure) 및 Redis 읽기 부하는 16.10~16.11에서 검토한다. 실시간 화면 상태 동기화는 7.3을 따른다.

### 9.3 저장 (Persister) [확정]
방마다 하나. 한 묶음(최대 1,000건 [가정])을 한 트랜잭션으로 처리한다.
```
1. last = room_cursor.last_stream_id
2. XREAD BLOCK 200 COUNT 1000 STREAMS room:{r}:chat last
3. BEGIN
   a. UPDATE room_cursor SET last_stream_id = :new WHERE chat_room_id = :r AND last_stream_id = :last
      → 0행이면 롤백 (다른 처리자가 먼저 커밋함: 펜싱)
   b. 이미 있는 client_msg_id 걸러 내기 → chat_messages 묶음 INSERT
   c. 진행 중 선착순이 있으면 판정 (9.4)
   COMMIT
4. 커밋 뒤: 알림은 Worker의 Web Push 대상. 마감이면 GIVEAWAY_CLOSED 방 UI 상태 제공 (전달 방식은 7.3 검토)
```
- 일시 오류(연결, 교착)는 점점 길게 기다렸다 다시 시도한다. 중복 키 같은 데이터 오류는 그 방을 멈추고 알람을 띄운다.
- 종료: `SmartLifecycle.stop(Runnable)`. 트랜잭션 제한(예: 5초) < 대기 20초 < Spring 종료 단계(25초) < Docker 유예(30초).
- 처리량 [가정]: 묶음당 약 20~50ms → 초당 약 2만 건. 방당 버스트(1,667건/s)의 약 12배.

### 9.4 선착순 판정 [확정, ADR-007·012]
1. 호스트 시작 시 경품 행 잠금 아래 유효 재고를 확인한다. 0개면 시작을 거절한다. 양수이면 Redis 접수 경계와 `min(capacity, 유효 미배정 재고)`를 저장하고 OPEN으로 전환한다. OPEN 중 쿠폰 추가·삭제는 차단한다.
2. Persister가 채팅을 묶음 저장하는 DB 트랜잭션에서 경품 행을 잠그고 `seq` 순서로 본다. `acceptedAt ≥ opens_at`, OPEN, 유효 채팅, 호스트 아님, 기존 동일 경품·대체 계열 당첨 아님을 확인한다. 같은 이벤트 계정당 한 번이다.
3. 확정된 시작 상한과 현재 유효 재고로 범위를 제한한다. 한 사람마다 쿠폰 한 장을 함께 잠금·배정할 수 있을 때 당첨과 당첨·지급 알림을 기록한다. 조건부 UPDATE와 UNIQUE를 마지막 방어로 사용한다.
4. 상한 도달 또는 현재 유효 재고 소진 시 CLOSED. DB 커밋 후 `GIVEAWAY_CLOSED`를 표시한다. MVP는 방의 마감 상태와 본인 당첨 조회를 사용한다.
5. [추후 구현] 마감 묶음의 나머지 응모자에게만 개인 화면 `ENTRY_RESULT(CLOSED)`를 제공하는 계약(기존 DB 기록 없음)을 보존한다. 다음 묶음은 방의 마감 상태만 받는다. 개인 전달 방식은 미정이고 Web Push 3종에 미당첨 알림을 추가하지 않는다.

- 원래 경품 행 조건부 UPDATE, 선착순 사전 당첨 슬롯 없음(ADR-004·012)을 유지한다. 같은 경품의 쿠폰 작업도 경품 행을 먼저 잠근다. Persister의 `lock_timeout` 2초(기존 초기값)를 넘으면 채팅 묶음을 롤백하고 재시도한다.
- 결과 표시는 접수 뒤 0.1초 안팎 [가정], 초기 목표 p99 2초.

### 9.5 랜덤 추첨 [확정, ADR-001·003·012]
```
호스트 "마감" → cutoff_seq = 현재 room:{r}:seq 저장, status = CLOSED
            → Persister가 마감 지점까지 저장했는지 대기 (워터마크)
            → SELECT DISTINCT user_id FROM chat_messages
                WHERE chat_room_id = :r AND chat_seq <= :cutoff_seq
                  (+ chat_rooms.host_id 제외)
            → SecureRandom: min(정원, 후보 수, 가용 쿠폰 수) → 당첨(win_rank), 쿠폰 배정, 알림을 함께 커밋
            → status = DRAWN
```
- 대상은 **접수 순번**으로 정하므로 저장이 늦어도 대상은 바뀌지 않는다. 추첨이 늦게 시작될 뿐이다.
- 마감 순간 Stream 위치까지 Persister 커서가 진행했는지 확인한다(16.4 원문 방식). 저장이 늦으면 기다린다. 30초 알람·재시도 수치는 원문 구현안(14·17장).
- 다시 볼 조건: 마감 → 저장 완료 대기 p99 > 3초. 저장·조회 병목을 먼저 측정한다. 기본 설계는 Redis 후보 집합 없이 PostgreSQL로 추첨한다.

### 9.6 쿠폰 배정과 수령 [확정]
- [MVP] 당첨과 지급을 하나의 DB 트랜잭션에서 확정한다. 경품 → 당첨자 → 쿠폰의 잠금 순서를 지키며, 등록·삭제·배정도 경품 행부터 잠근다. 유효 재고가 없거나 배정 실패가 발생하면 쿠폰 없는 당첨을 커밋하지 않는다. 실제 배정·당첨 알림도 같은 트랜잭션에 쓴다.
- [MVP] 본인 쿠폰 원본은 짧은 만료 서명 URL로 제공한다. 당첨자가 수령 확인하면 최초 claimed_at을 보존한다. 재고 추가 요청은 MVP에서 대기 당첨자 배정을 시작하지 않는다.
- [추후 구현] 재고 부족에 따른 COUPON_PENDING, 재고 추가 시 win_rank순 배정, 실패분 다시 배정 및 호스트 수동 지급의 원래 설계를 16.5에 보존한다. 기존 설계는 Reconciler를 두지 않는다.

### 9.7 질문 추출·묶기
```
Stream ─XREADGROUP classifier→ DB 저장 확인 → 1단계 규칙 판별
                                              ├─ 구체적인 문의 → PENDING_EMBED
                                              ├─ 확인 필요 → CANDIDATE
                                              └─ 일반 채팅 → 질문 행 생성 생략
CANDIDATE ─[2단계 LLM 판별, 최대 5건]→ PENDING_EMBED / REJECTED / UNVERIFIED
PENDING_EMBED ─[3단계 임베딩 최대 5건 → 벡터 저장 → 필요 시 의미 재판정 → 방 잠금 안에서 그룹 편입]→ GROUPED / FAILED
```
- **규칙 판별** · 유니코드를 정규화하고 URL을 제거한다. 기호·자모, 단독 응모, 문맥 없는 반응은 제외한다. 물음표나 의문형 어미만으로 확정하지 않는다. 행사·발표 대상과 구체적인 시간·장소·방법·가능 여부 등의 문의가 함께 확인되고 청중을 부르는 표현이 없으면 바로 임베딩 단계로 보낸다.
- **모델 판별** · 의문사·어미·요청 등 문의 단서가 있지만 규칙만으로 확정하기 어려운 문장을 검토한다. 길이만으로 보내지 않는다. “행사 끝났나요”처럼 확정 규칙 밖의 의문형과 “다들 화면이 안 보이는데 화면 공유 켜져 있나요?” 같은 공통 장애 문의도 검토한다. 청중을 지칭하는 단어 하나로 제외하지 않는다. “주차 가능?” 같은 축약형과 “화면을 크게 해주시면 좋겠습니다” 같은 정중한 조치 요청, 인사말로 시작하는 영문 문의도 검토한다. 물음표 위치에 관계없이 앞 문장의 문의 단서를 검사하며, 판별 입력에서만 물음표 직후의 단독 감사 인사를 생략한다. 각 채팅에서 호스트나 발표자에게 요구하는 정보나 조치가 분명할 때만 질문으로 인정한다. 청중끼리의 대화·감탄·의도 불명은 제외한다. 모델 호출이나 응답 검증 실패는 일반 채팅 판정과 구분한다.
- **판별 경계** · 경품 진행 여부로 질문을 차단하지 않는다. “응모합니다”와 “받고 싶어요”는 질문에서만 제외하고 “응모 방법 알려주세요”와 “발표 자료 받고 싶어요”처럼 구체적인 문의나 요청은 판별한다. LLM은 단순 참여 의사와 답변·자료·진행 조치 요청을 구분한다. 채팅 저장과 경품 판정에는 영향을 주지 않는다. [오분류 원인과 검증](../troubleshooting/question-intent.md)
- **외부 호출은 트랜잭션 밖:** 짧게 가져오기(임대·토큰·시도 횟수 커밋) → API 호출 → 짧게 반영(토큰·버전 재확인). 한 방에서도 서로 다른 질문 묶음을 병렬 호출한다. 그룹 편입은 방별로 한 번에 하나의 트랜잭션에서 처리한다(16.8).
- **편입 조건** 같은 행사에서 답변 가능한 그룹 중 대표와 답변 조건이 충돌하는 후보를 먼저 제외한다. 최근접 및 대표 유사도, 다음 후보와의 격차를 모두 확인한다. 동일 유형과 공통 표현 또는 정규화한 단일 대상이 확인되면 보조 기준을 적용한다. 규칙으로 결정하지 못한 경우 small 행사는 새 그룹을 만든다. large 행사는 적격 후보가 있을 때만 GPT-4o mini로 재판정한다. 후보가 없거나 재판정으로도 편입할 수 없으면 새 그룹을 만든다. 반영 도중 아직 판정하지 않은 비교가 필요해지면 다음 순회에 다시 판단한다(16.8).
- **방 잠금 계약:** 그룹 편입, 질문 최초 저장, 답변 시작·완료 및 지원이 결정될 경우 군집 편입 전 실패 후보의 수동 판정은 같은 `pg_advisory_xact_lock(방 ID)`를 먼저 잡는다. `content_version` 검증으로 수동 판정 전에 시작한 워커 결과를 거절한다(16.6).
- **실패:** LLM 실패 3회 → "확인 안 됨" 상태로 호스트에게만 보이기 [추천] (자동 편입·알림 없음. 원문 대안: 질문으로 올림). 조회·표시는 MVP다. 개별 판정은 8.2·16.6의 추후 설계를 적용한다. 임베딩 실패 5회 → `FAILED`, 묶이지 않은 질문으로 표시 + 알람.
- **QA-17 운영 경보** · 분류 워커는 `UNVERIFIED` 또는 `FAILED` 전환이 커밋된 뒤 `QUESTION_CLASSIFICATION_FAILED` 경고와 `qkok.question.classification.failures` 누적 건수를 기록한다. 즉시 중단한 입력·요청 오류와 마지막 작업권 만료(`LEASE_EXPIRED`)도 포함한다. 재시도 대기, 무효 결과, 롤백은 세지 않는다.
- 지표 태그는 `stage`(LLM·EMBEDDING)와 `reason`(오류 분류)만 사용한다. 운영 로그에서 행사 ID와 실패 상태, 건수를 확인한다. 질문 원문·사용자 정보·작업 토큰은 기록하지 않는다. 지표는 프로세스 단위이며 외부 알림 채널과 집계는 OPS-13에서 연동한다.
- **개인정보:** 외부 전송 전 전화번호·이메일·긴 숫자열 마스킹. 닉네임·사용자 ID는 보내지 않음.
- SSAFY GMS의 `gpt-4o-mini`로 질문 후보를 판별한다. 1,536차원 벡터는 기존 행사에서 small, V13 적용 후 생성한 행사에서 large를 사용한다. 신규 행사는 모호한 후보만 같은 GPT 모델로 재판정한다. 각 호출은 최대 5건이며 대기 항목이 더 적어도 처리한다. 질문 묶음 편입 p95는 4.3의 평상시 5초·대규모 트래픽 10초 기준으로 평가한다. 기존 [질문 판별·임베딩 설계](../design/qa-76-gms-question-models.md)와 [운영 워커 전환 결과](../troubleshooting/question-clustering.md#qa-127-운영-코드-검증)를 참고한다.

### 9.8 답변과 알림 [확정]
- 호스트가 답변을 시작하면 행사 잠금 안에서 묶음을 `ANSWERING`으로 바꾸고 유효 질문자마다 시작 알림을 기록한다. 커밋된 알림이 Web Push 대상이다.
- 답변 중에도 유사도 기준을 충족하면 같은 묶음에 편입하며 내 질문에서 진행 상태를 볼 수 있다. 늦게 편입된 질문자에 대한 추가 Push는 [추후 구현 QA-04]에서 편입과 같은 트랜잭션에 기록하고 묶음·질문자별 중복을 막는다.
- 수동 완료, 다음 답변 시작 또는 행사 종료 시 상태와 완료 시각을 저장한다. 완료 알림은 없다. 새 질문은 완료 묶음에 편입하지 않는다. 다른 대기·답변 중 묶음에도 맞지 않으면 새 묶음을 만든다(16.8).

### 9.9 개인 알림 전달과 웹 푸시 [확정, ADR-013 및 12/7]
```
업무와 함께 DB 커밋 (notifications, due_at = 생성 시각)
 → 워커 푸시 발송기가 FOR UPDATE SKIP LOCKED로 가져가 웹 푸시
 → 앱 알림 목록의 조회 경로: /api/me/notifications (Push 구독·기기 수신과 독립)
```
- 웹 푸시 대상: 답변 시작, 당첨, 기프티콘 지급. 답변 완료·관련 답변·"마감"은 푸시 대상이 아니다.
- 서비스 워커가 `tag = 알림 ID`로 중복을 합친다. 푸시 내용에 쿠폰·개인정보를 넣지 않는다. 서버는 대상 URL을 제공한다. 기기 알림을 눌러 대상 화면을 여는 동작은 [추후 구현 NOTI-05]이며 앱의 알림 내역 조회는 유지한다.
- 404·410을 받은 구독은 발송 이후 갱신되지 않은 경우 삭제한다(NOTI-09). 직접 해지와 로그아웃 시 구독 정리는 [추후 구현 NOTI-02·11]. iOS는 16.4 이상, 홈 화면에 추가한 웹 앱만 수신(원문, 정책 재확인 필요).
- 발송기는 수신자별 ID·내용으로 독립 발송한다(8.3, 16.9).

### 9.10 당첨 발표 순간의 읽기 몰림 [추천]
기획서의 "당첨 발표 시 집중되는 요청"에 대한 대책이다. 선착순 시작이 **쓰기** 몰림이라면, 당첨 발표는 **읽기** 몰림이다.
- **먼저 밀어 주는 원문 추천안:** 당첨자에게는 Web Push, 방 전체에는 방 UI 이벤트로 "결과 발표"를 보낸다. 새로고침 요청을 줄이는 효과를 측정한다.
- **현황판 짧은 캐시 [원문 참고안]:** API 컨테이너가 현황판 응답을 경품별로 약 1초 메모리에 캐시하면, 1만 명이 동시에 열어도 DB 조회는 초당 컨테이너 수만큼이다. 현황판은 몇 초 늦어도 되는 화면이라는 원문 전제다. 캐시 적용·방식·TTL·조회 최적화는 담당 구현자가 판단한다.
- **내 당첨 조회는 본인 행만** 읽는다 (`giveaway_winners`의 `(giveaway_id, user_id)` UK).
- 측정: 발표 직후 현황판 p99, DB 조회 수.
- **구현과 실측 (RESULT-117):** API가 방별 현황판 내용을 1초(`qkok.board.cache-ttl`) 메모리에 보관한다. 보관 시간은 조회가 끝난 시각부터 세고, 조회가 끝나기 전에 들어온 요청은 보관 시간이 지났어도 진행 중인 조회 한 번을 함께 기다린다(DB가 느려질 때 같은 방 조회가 겹쳐 쌓이지 않게). 조회 실패는 보관하지 않는다. 입장 권한은 15장대로 매 요청 DB로 확인한다. 로컬 PostgreSQL에서 당첨자 100명·참여자 200명 행사에 40개 스레드로 현황판과 본인 당첨 조회(`GET /api/me/wins`)를 1,000건씩 번갈아 보낸 서비스 계층 측정(5회): 보관 1초는 현황판 p99 85~198ms(p50 약 5ms), 본인 당첨 p99 115~211ms(p50 약 1.5ms), DB 현황판 조회 1회. 보관 0초(진행 중 조회 공유만)는 현황판 p99 32~55ms, 본인 당첨 p99 33~42ms, 현황판 조회 52~60회. 권한 확인·본인 당첨 조회·읽기 전용 트랜잭션 설정을 포함한 JDBC 문장 수는 두 경우 모두 약 4,000건(요청당 약 2건)으로, 캐시는 현황판 쿼리만 줄인다. 모든 경로가 목표 p99 1초 이하다. 보관 1초 쪽 p99가 높은 것은 첫 조회를 기다리는 요청과 커넥션 풀 경합으로 본다. (이전 구현에서 공유 없이 매번 조회하면 현황판 조회가 요청 수와 거의 같았다.) HTTP·네트워크와 여러 API 인스턴스는 포함하지 않았다(OPS-03 부하 테스트에서 확인).

---

## 10. 장애와 복구

### 10.1 Redis 기계 장애 런북 [확정, ADR-005]

`redis-recovery` 실행기와 확정 결과 보호, 대체 경품 이관(16.12)은 유지한다. 아래 절차의 운영 환경 구성과 전체 장애 복구 훈련은 [추후 구현 OPS-01·02]이다.

| 단계 | 할 일 |
| --- | --- |
| 1. 감지 | Redis 헬스 체크·채팅 Lua 오류율 알람. 응답을 못 받은 채팅은 "결과 모름" → 같은 `clientMsgId`로 재전송 |
| 2. 접수 차단 | 그 방 채팅 접수 중단 |
| 3. Persister 정지 | 진행 중 트랜잭션 종료 확인, 임대 삭제 |
| 4. 재시작 | EBS의 AOF로 Redis 기동 |
| 5. 순번 복구 | `seq = max(Redis 카운터, Stream 최대 seq, DB MAX(chat_seq)) + 여유값(예: 1,000)` |
| 6. Stream ID 복구 | `XSETID`로 `max(Stream 마지막 ID, room_cursor)` 이상 (없으면 컨슈머 그룹과 함께 생성) |
| 7. Persister 재시작 | 진행 중 선착순의 남은 Stream 평가와 기존 경품 CLOSED 처리를 수행한다. 대체 경품의 설정 정원은 기존 확정 상한에서 확정 당첨자를 뺀 자리(최소 0)로 제한하고 `replaces_giveaway_id`와 같은 `lineage_id`를 사용한다. 기존 당첨자와 쿠폰 배정은 그대로 둔다. 유효한 미배정 쿠폰을 대체 경품으로 이관한 뒤 호스트가 시작하며, 재고가 0개면 시작을 거절한다(16.12). |
| 8. 랜덤 진행 중이었다면 | 마감 전: "채팅 한 번 더" 공지. 마감 뒤 추첨 전: 마감 무효(`CLOSED → OPEN`, 16.12), 정책 변경 공지 후 다시 마감 |
| 9. 분류 재실행 | 저장이 끝난 행사와 장애 전후 채팅 순번 구간을 확인한다. [OPS-04 복구 명령](../design/ops-04-question-recovery.md)으로 1단계 규칙을 재실행한다. 누락된 후보만 추가하며 기존 판별 결과는 유지한다(16.8). |
| 10. 재개·기록 | 접수 재개, 유실 구간(복원된 마지막 `acceptedAt` ~ 장애 시각) 기록 |

채팅 전파용 Chat Server 커서의 검증·복구·재개 방법은 [추후 구현 CHAT-13]에서 검증한다(16.10). 위 순번·Stream ID 복구와 Persister·분류기 런북은 그대로 적용한다.


잃는 것은 항상 **마지막 몇 초(끝부분)**다. 확정된 당첨은 잃어버린 메시지보다 먼저 보낸 사람들이라 취소하지 않는다. 다만 잃어버린 사람의 순위는 되살릴 수 없으므로 진행 중 선착순은 닫고 새로 연다.

### 10.2 그 밖의 장애
| 장애 | 영향 | 대응 |
| --- | --- | --- |
| 채팅 컨테이너 1대 장애 | 그 노드 연결 단절 | 다른 노드는 계속 전파한다. 재구독한 연결은 최근 50건까지 보충한다. 서버 커서 복구는 16.10의 후속 범위다. |
| Persister 정지 | 저장·판정 지연, Stream 누적 | Chat Server는 Stream 읽기와 배치 전파를 계속한다. Persister 컨테이너 자동 재시작, 커서부터 재개. Stream 지연 알람 |
| 분류기 정지 | 질문 묶음 지연 | 채팅·저장 영향 없음. PEL에서 30초 이상 대기한 항목을 넘겨받아 재처리(16.8) |
| LLM·임베딩 API 장애 | 판별·묶음 지연 | 재시도, 회로 차단. 규칙으로 확실한 질문은 계속 표시. 후보 탭 |
| XREAD 또는 Chat Server 전파 지연 | 해당 노드에서 배치 송신 지연 | 다른 노드는 자체 읽기 커서로 독립 전파. 서버 복구·역압은 16.10, 재구독 시 최근 50건까지 보충 |
| 화면 상태 Pub/Sub 메시지 유실(채택 시) | 화면 상태 갱신 지연·누락 | 기존 화면을 다시 열거나 연결할 때 현재 상태 조회. 채팅과 개인 Web Push는 독립 경로 |
| 웹 푸시 실패 | 일부 미수신 | 재시도 한도, 만료 구독 삭제, 알림 목록에는 남음 |

---

## 11. 보안과 개인정보
- **쿠폰 이미지:** S3 퍼블릭 차단, UUID 키, IAM 역할(액세스 키 없음), 버전 관리 끔, 당첨자 본인에게만 짧은 만료 서명 URL. 캡처 공유는 막을 수 없고, 지키는 범위는 "당첨자 외에는 볼 수 없다"까지.
- **외부 AI 전송:** 본문만, 개인정보 마스킹. 업체별 데이터 보관·학습 사용 설정 확인 [미정]. 로그에는 본문 대신 ID·오류 코드.
- **웹 푸시:** VAPID 비공개 키는 비밀 저장소에 보관. 푸시 내용에 쿠폰·개인정보 없음.
- **공개 현황판:** 행사 참여자만, 당첨자 마스킹.
- **인증** · API와 Chat은 JWT 검증을 켜면 같은 Redis에서 폐기 여부를 반드시 확인한다. 폐기 상태를 확인할 수 없으면 인증을 중단한다. 폐기 기록은 원래 만료 시각까지 유지한다. 별도 재발급은 [추후 구현]이다. [JWT 상세 설계](../design/auth-04-jwt-validation.md#로그아웃과-탈취-대응)
- **도배 방지:** 사용자별 채팅 속도 제한.

---

## 12. 결정 기록 요약

| ADR | 결정 | 날짜 |
| --- | --- | --- |
| 001 | 랜덤 대상은 컬럼 추가 없이 `UK(chat_room_id, chat_seq)`로 `chat_messages` 조회 | 12/2 |
| 002 | `chat_messages` 현재 구성 유지 | 12/2 |
| 003 | `cutoff_seq` 랜덤 전용으로 유지 | 12/2 |
| 004 | 사전 슬롯 없이 `giveaways` 조건부 UPDATE (근거는 ADR-012로 갱신: Persister 하나라 경쟁 없음) | 12/2 |
| 005 | 기계 장애 시 약 1초 채팅 유실 허용, 런북 대응 | 12/4 |
| 006 | Redis Stream 사용, Kafka 쓰지 않음 | 12/4 |
| 007 | 선착순은 Persister가 DB 트랜잭션에서 판정, Redis는 순서만. Reconciler 제외 | 12/4 |
| 008 | 채팅·API는 같은 서버의 다른 컨테이너, 이미지 하나 | 12/4 |
| 009 | PostgreSQL (pgvector) | 12/4 |
| 010 | 워커 한 대로 시작, 서버 분리·병렬화는 측정 후 | 12/4 (2차) |
| 011 | 외부 LLM·임베딩 API 호출 | 12/4 (2차) |
| 012 | 선착순·랜덤 판정은 DB, Redis 마감 표시 삭제, 개발 후 측정 | 12/4 (2차) |
| 013 | 웹 푸시 알림 MVP 포함 | 12/4 |

그 밖의 당시 결정: 질문 분류 워커는 Java (12/4), "질문으로 보내기" 버튼 없음 (12/4), 쿠폰 이미지만 (12/2, 12/7 이미지+직접 입력 코드로 변경), drand·응모자 해시 공개 제거 (12/1), 상태 이력 테이블 삭제 (12/1). ADR 표는 원래 날짜의 결정을 기록한다. 현재 알림 경로, Kafka 초기 제외 및 추가 합의는 문서 하단 변경이력 참조.

**ADR-006 후속 결정 · 실시간 채팅 전파(2026-12-07 추가 회의)**
- **배경.** 모든 정상 접수 채팅을 방 참가자에게 전달하는 요구에 맞춰 노드 간 전파 경로를 결정했다.
- **결정 [확정].** 각 Chat Server가 방별 독립 커서로 Redis Streams를 `XREAD`하고 일정 간격으로 모든 채팅을 묶어 자신의 WebSocket 구독자에게 전송한다. 전파 경로에 Redis Pub/Sub·공유 Consumer Group을 거치지 않으며 DB 커밋을 기다리지 않는다.
- **유지되는 경로.** Persister의 `XREAD` + PostgreSQL `room_cursor`, AI 분류의 `classifier` Consumer Group, 개인 알림의 Web Push를 유지한다. 화면 상태 동기화에서의 Redis Pub/Sub은 별도로 검토한다.
- **후속 설계.** 배치 주기·최대 크기, 서버별 읽기 커서 관리·장애 복구, 각 소비자의 진행 위치를 반영한 정리, 역압, Chat Server 증설 시 Redis 읽기 부하를 14장·16.10~16.11에서 검토한다.

**2026-12-08 적용 경계**
- 구독 승인 이후 실시간 전파를 유지하고, 개인 승인 응답으로 그 시점까지의 최근 채팅을 복원한다.
- ADR-004·007·012의 DB 트랜잭션을 유지하고 재고를 당첨의 추가 제약으로 적용한다. 선착순 재고 0 시작 거절, 진행 중 추가·삭제 차단을 반영한다. 당첨과 쿠폰 배정의 일부만 확정하지 않는다.


---

## 13. 측정 계획과 다시 볼 기준

**측정 방식:** 기획서의 "개선 전후 성능 비교"를 위해, 항목마다 **기준선 측정 → 병목 확인 → 개선 → 같은 조건으로 재측정** 순서로 기록한다. 부하는 단계별로 올린다(동시 접속 단계별 부하 테스트).

| 측정 | 다시 볼 기준 | 그때 할 일 |
| --- | --- | --- |
| 노드당 WebSocket 연결 한계 | — | 채팅 컨테이너 대수 결정 |
| 선착순 접수 → 당첨 커밋 p99 | > 2초 | Persister 1단계 튜닝 → 저장·판정 분리 → Redis 판정 재검토 |
| Persister 묶음 처리 시간, Stream 처리 지연 | 유입이 처리량의 70%를 계속 넘음 | 묶음·`COPY`·DB 사양 → 저장·판정 분리 → 병렬 저장 + 워터마크 |
| 랜덤 마감 → 저장 완료 대기 p99 | > 3초 | 커서 지연·저장/조회 병목 측정. 후보 집합은 PostgreSQL 기준 유지 |
| 워커 CPU, 같은 서버일 때 채팅 송신 지연 | 채팅 지연이 눈에 띄게 나빠짐 | 워커 서버 분리 (ADR-010) |
| Redis Stream 항목당 크기 (`MEMORY USAGE`) | 메모리 70% 근접 | 인스턴스 사양, 잘라 내기 주기 |
| Chat Server별 Stream 읽기·전파 지연, 배치 크기·송신 대기열, Redis 읽기 부하 | 임계값 [미정] | 평시·버스트에 접수 대비 수신을 대조하고, Chat Server 증설과 느린 노드·클라이언트의 영향을 같은 조건에서 측정 |
| Pub/Sub 출력 버퍼(화면 상태용으로 채택 시) | 원문 지표인 기본 한도 근접 | 상태 채널 구독 구조 및 노드·세션 송신 병목 확인 |
| 질문 판별 정밀도·재현율, 편입 정밀도 | 목표 미달 | 규칙·기준값·모델 조정 |
| Web Push 서비스 수락·기기 수신·실패, 알림 커밋 → 발송 지연 | 4.3 초기 기준 | 구독 상태, 워커 선점·재시도·발송 지연 확인 |

---

## 14. 미결 사항

| 분류 | 항목 | 추천 |
| --- | --- | --- |
| AI 품질·성능 평가 | 기준값(τ, τ_rep, δ), 평가 데이터 출처·라벨링 담당, 외부 전송 데이터 정책, 목표 부하에서 p95·GMS 할당량 | 규칙 + Spring AI/외부 API. 원문 후보를 같은 평가 데이터로 비교, 편입 정밀도 ≥ 95% |
| 질문 분류 세부 | 부하에 따른 재시도·작업권 설정 검증, 실패 후보의 수동 판정과 편집·제외 경계, 질문자 수 재계산 비용과 편입 시각 | 작업 토큰과 내용 버전 검증, 후보 선택·재판정은 16.8 적용 |
| 랜덤 추첨 | 16.4의 워터마크 비교·경계 예외, 대기 알람의 운영값 및 장기 지연 대응 | Persister 커서 기준. 저장 완료까지 대기 |
| JWT | 쿠키 전달, Redis 폐기·연결 종료는 8장과 인증 설계에 따른다. 재발급은 추후 구현 | Rotation과 재발급 수단은 후속 범위 |
| 전체 채팅 배치 전파 | 승인에 사용하는 경계의 기술적 구현, 묶음 전송 주기·최대 크기, 서버 커서·장애 복구, 각 소비자 위치를 고려한 Stream 정리, 느린 노드·클라이언트 역압, 수평 확장 Redis 읽기 부하 | 승인 시 최근 50건까지 복원. 더 오래된 이력 탐색은 후속 범위 |
| 실시간 화면 상태 | 질문 군집 갱신, 행사 시작·종료, 경품 이벤트·당첨 결과의 Pub/Sub 사용 여부 | 채팅 전파와 별도(7.3) |
| 선착순 미당첨 결과 | [추후 구현] 닫히는 묶음의 개인 UI 결과 전달 방식 | `ENTRY_RESULT(CLOSED)`를 보존. Web Push 3종과 별개 |
| Redis | 실제 트래픽에 맞는 도배 제한 횟수와 창 길이 | 행사·사용자별 고정 창, 기본 5초에 5건(16.1) |
| Stream 정리 | 행사 중에도 처리 끝난 부분을 정리한다는 기존 ADR-006 원칙. Chat Server 진행 위치의 반영 기준은 미정 | 기존 Persister·AI 경계를 보존하고 새 소비자 기준을 검토(16.11) |
| 스택 | RDS 사용 여부 | 웹 푸시는 JDK HttpClient로 발송한다. 프레임워크 버전은 5장 빌드 설정 참고 |
| 추후 구현 세부 | 8.11 사유 이력 범위, 신고 접수 후 처리·쿠폰 무효 및 대체 배정의 적용 범위·무효 사유, 수동 지급 권한·UI, 편입 전 후보 수동 판정 권한 | MVP는 표준 배정·수령·자동 분류·실패 표시 적용 |
| 발표 | iOS 휴대폰 알림 조건(홈 화면 추가) 안내 방식과 시연 기기 | — |
| 읽기 몰림 | 당첨 발표 직후 대책(9.10) 세부 구현 | 결과 상태 전파 및 1초 현황판 캐시는 원문 참고. 캐싱·조회 최적화는 구현자 판단 |
| ERD | PostgreSQL 변환, 6장 변경 항목 반영 | `giveaway_entries`는 랜덤 후보 스냅샷 용도 [확정] |
| 그림 | 이후 기술 변경 시 최신 설계와 그림 대조 | 요약의 채팅·선착순·랜덤·질문·알림 그림에 MVP 적용 경계 반영. 전체 구성과 Redis 복구 그림 유지 |
| 확장 | 한 방 처리량이 모자랄 때의 계획 확정 | 측정 → 튜닝 → 저장·판정 분리 → 병렬 저장 |
| Redis 장애 대체 경품 재고 | [확정] 기존 경품의 유효한 미배정 쿠폰을 대체 경품에서 그대로 사용한다. | 확정 배정·당첨 보존. 같은 계열 중복 방지, 재고 0 시작 거절 및 이관 재시도 안전성 적용(10.1·16.12). |

---

# 구현 부록

15~21장은 이 스펙만 보고 개발할 수 있도록 정한 세부 사항이다. 별도 표시가 없으면 모두 **[추천]**이고, 숫자 설정값은 **[가정]**으로 부하테스트에서 조정한다.

## 15. 권한

역할: **호스트**(행사를 만든 사람, `chat_rooms.host_id`), **참여자**(입장한 사용자, `chat_room_participants`). 당첨자 본인(`giveaway_winners.user_id`)은 참여자 권한에 본인 쿠폰 권한을 가진다.

| 동작 | 호스트 | 참여자 | 비고 |
| --- | :---: | :---: | --- |
| 행사 생성 | 로그인 사용자 누구나 | | |
| 행사 수정·시작·종료 | O | | |
| 채팅 보내기 | O | O | `LIVE`일 때만. 전체 채팅 전파 |
| 질문 그룹·실패 후보 조회, 질문 판정 | O | | 수동 판정 및 인접 수동 조작의 적용 범위는 16.6 참조 |
| 답변 시작·완료 | O | | |
| 경품 생성·시작·취소·마감·추첨 재시도 | O | | |
| 기프티콘 등록·배정 전 삭제 | O | | 진행 중 선착순의 추가·삭제 차단. 수정·호스트 무효·재배정은 추후 (3.2·16.5) |
| 현황판 조회, 내 질문·내 당첨·알림 조회 | O | O | 행사는 본인 호스트 또는 기존 참여 자격, 개인 자료는 본인만(3.3의 행사 참여자 범위 적용) |
| 쿠폰 이미지 열기, 수령 확인, 사용 불가 신고 | | 당첨자 본인 | 신고 처리 흐름은 [미정] |
| 경품 응모 대상 | X | O | 호스트는 선착순·랜덤 대상에서 제외 |

- 권한 확인은 API에서 매 요청마다 DB로 한다 (요청량이 적음).
- 채팅 경로(초당 수천 건)에서는 DB를 보지 않는다. **구독할 때 한 번** 입장 여부를 DB로 확인해 WebSocket 세션 속성에 `joinedRooms`를 넣어 두고, 채팅마다 그것만 본다. 행사 상태는 `SCHEDULED → LIVE → ENDED`로만 바뀌므로 채팅 노드가 `ENDED`를 한 번 DB에서 보면 메모리에 계속 기억하고, `LIVE`는 1분 동안 기억한 뒤 다시 조회한다(종료 7일 뒤 `ended` 표시가 만료돼도 1분 안에 종료를 알아챔). `SCHEDULED`는 기억하지 않아 시작 직후 첫 채팅부터 바로 `LIVE`를 본다(주기 조회 없음). 조회 실패는 기억하지 않고 `TEMPORARILY_UNAVAILABLE`로 응답한다. 메모리가 늦게 갱신돼도 Redis의 `room:{r}:ended` 표시가 최종으로 막는다.
- **경품 응모 자격(호스트 제외)은 캐시를 쓰지 않는다.** 선착순 판정과 랜덤 추첨 트랜잭션 안에서 `chat_rooms.host_id`를 DB로 조회한다. 질문 규칙에서의 호스트 채팅 제외처럼 당첨 결과에 영향이 없는 곳의 30초 캐시는 원문 추천안으로 유지한다.

**행사 종료(`ENDED`) 뒤**
| 할 수 있음 | 할 수 없음 |
| --- | --- |
| 현황판, 내 질문·내 당첨·알림 조회 | 채팅 보내기, 새 입장 |
| 쿠폰 원본 열기·수령 확인은 유지. 종료 후 허용하는 쿠폰 관리 작업은 3.2와 권한 계약을 따름. 수정·호스트 무효·지급 대기·재배정·신고는 추후 구현 | 경품 생성·시작·마감. 종료 때 준비 중 `SCHEDULED`와 진행 중 `OPEN` 경품은 자동 종료. 마감된 랜덤은 Worker가 계속 수행 |
| 이미 마감된(`CLOSED`) 랜덤 경품의 추첨 (자동 추첨 스캐너가 계속 시도, 호스트 `/draw` 재시도도 허용) | |
| 질문 그룹 조회, 이미 완료된 답변의 완료 결과 재조회 | 답변 시작 |

---

## 16. 구현 상세

### 16.1 채팅 Lua (Redis 7.x)

[채팅 접수 Lua 원본](../../backend/src/main/resources/lua/accept_chat.lua)과 [호출 서비스](../../backend/src/main/java/com/team12/platform/chat/lua/ChatAcceptanceService.java)를 함께 본다. 아래는 서비스가 넘기는 순서다. 검사 순서는 7.4를 따른다.

| 입력 | 순서대로 전달하는 값 |
| --- | --- |
| `KEYS[1..3]` | `room:{r}:seq`, `room:{r}:chat`, `room:{r}:ended` |
| `KEYS[4..6]` | `room:{r}:ratelimit:{u}`, `room:{r}:dedup:{u}:{clientMsgId}`, `room:{r}:paused` |
| `ARGV[1..4]` | `userId`, `nickname`, `text`, `clientMsgId` |
| `ARGV[5..8]` | `rateMax`, `rateWindowMillis`, `dedupTtlMillis`, `knownEnded` (`1`이면 DB에서 종료 확인) |

반환 형식은 문자열 3개다. `OK`·`DUP` 뒤에는 순번과 접수 시각(epoch 마이크로초), `RATE_LIMITED` 뒤에는 재시도까지 남은 초와 빈 문자열, `ENDED`·`PAUSED` 뒤에는 빈 문자열 두 개가 온다.

- 채팅 노드는 Lua 호출 전에 메모리의 `joinedRooms`, 글자 수(1~500 코드포인트, 빈 문자열과 NUL 문자 포함 본문 거절, 공백만 있는 본문은 원문 그대로 허용. NUL은 PostgreSQL 텍스트 컬럼에 저장할 수 없어 Persister를 멈추게 한다), `clientMsgId`의 UUID 형식, 방이 **아직 시작 전(`SCHEDULED`)이 아닌지**만 확인한다. `clientMsgId`는 소문자로 정규화해 Lua에 넘긴다(같은 메시지가 대소문자 차이로 다른 키가 되지 않게). 종료 여부는 Lua가 중복 확인 후 `ended`와 `knownEnded`로 판단한다 (그래야 종료 직후 재전송도 원래 결과를 받는다).
- 결과에 따라 `/user/queue/events`로 `CHAT_ACCEPTED`(OK, DUP) 또는 `CHAT_REJECTED`(`RATE_LIMITED` + `retryAfterSeconds`, `ENDED` → `EVENT_NOT_LIVE`, `PAUSED` → `TEMPORARILY_UNAVAILABLE`)를 같은 노드가 바로 보낸다. `acceptedAt`은 ISO-8601로 바꿔 보낸다.
- **[구현, CHAT-07, CHAT-08]** 현재 키 순서는 `seq, chat, ended, ratelimit, dedup, paused`이고 ARGV에 `knownEnded`(DB가 ENDED면 `1`)를 더한다. 순서: 중복 확인(있으면 `DUP`, 종료 뒤에도) → 종료(`ended` 표시 또는 `knownEnded`) → 복구 중지(`room:{r}:paused`, OPS-02, 있으면 `TEMPORARILY_UNAVAILABLE`, 도배 횟수 쓰지 않음) → 도배 제한(`room:{r}:ratelimit:{u}` 고정 창, 초과 시 순번과 Stream 변화 없이 `RATE_LIMITED`와 남은 `PTTL` 밀리초를 초로 올림, 최소 1초) → 순번, XADD → 중복 키 `SET PX`. 기간은 밀리초로 넘긴다(`PEXPIRE`, `PX`). 방 상태 DB 조회가 실패하면 중복 키만 읽어 이미 접수한 재전송에는 처음 결과를 돌려주고, 새 채팅은 `TEMPORARILY_UNAVAILABLE`로 거절한다. `dedup-ttl`은 클라이언트 재전송 기간(9.2, 60초) 이상이어야 한다. 채팅 노드는 `SCHEDULED`와 없는 방만 Lua 전에 거절하고, `ENDED`인 방은 `knownEnded`로 Lua에 보낸다(종료 7일 뒤 `ended` 표시가 만료돼도 새 채팅은 거절, 재전송은 dedup 기간 안이면 처음 결과). 설정은 `qkok.chat.accept.rate-max`, `rate-window`, `dedup-ttl`(기본 5건, 5초, 600초). 재전송은 도배 제한 횟수에 들어가지 않는다.
- Redis 연결 실패와 타임아웃(예: 500ms)이면 `CHAT_REJECTED(TEMPORARILY_UNAVAILABLE)`. 클라이언트는 같은 `clientMsgId`로 재시도하고, 서버는 직접 재실행하지 않는다(타임아웃이어도 Lua가 이미 실행됐을 수 있다). 그 밖의 Redis 명령 오류(예: WRONGTYPE)와 Lua 반환 형식 위반은 재시도로 낫지 않으므로 서버 내부에서 일시 장애로 분류하지 않고 경보 대상 오류로 남긴다. 이때 클라이언트가 받을 응답은 [미정]이다.
- seq는 `INCR` 뒤 `GET`으로 문자열을 받아 Stream, dedup, 반환에 같은 값을 쓴다. Lua 숫자를 문자열로 이을 때 생기는 지수 표기를 피하고, 반환 원소가 모두 문자열이 되게 한다(정수로 반환하면 Java에는 `Long`으로 도착한다).

### 16.2 Persister 한 묶음 (방마다, 워커)

```text
loop while running and lease "room:{r}:lease:persister" is mine:
  last    = SELECT last_stream_id FROM room_cursor WHERE chat_room_id = :r
  records = XREAD COUNT 1000 BLOCK 200 STREAMS room:{r}:chat <last>
  if records is empty: continue
  newLast = id of the last record

  BEGIN  -- READ COMMITTED
    -- 1) fencing first: a stale persister gets 0 rows and stops here
    UPDATE room_cursor SET last_stream_id = :newLast, updated_at = now()
     WHERE chat_room_id = :r AND last_stream_id = :last;
    if 0 rows: ROLLBACK; continue

    -- 2) store chats; resent messages are skipped by the client_msg_id UK
    INSERT INTO chat_messages (chat_room_id, chat_seq, user_id, content, client_msg_id, received_at)
    VALUES (...), (...), ...
    ON CONFLICT (chat_room_id, user_id, client_msg_id) DO NOTHING
    RETURNING chat_seq, user_id, received_at;          -- only newly inserted rows are judged

    -- 3) first-come judging (16.3) on the returned rows, in chat_seq order
  COMMIT

  after commit: notifications are available to the Web Push worker;
                on close: provide GIVEAWAY_CLOSED to the room (state transport: 7.3; ENTRY_RESULT UI route: 9.4)
```
- `(chat_room_id, chat_seq)` 충돌은 `ON CONFLICT` 대상이 아니라 예외가 난다. 이것은 데이터 문제(예: Redis 복구 때 순번을 올리지 않음)라서 **그 방을 멈추고 알람**을 띄운다.
- 트랜잭션 시작 때 `SET LOCAL lock_timeout = '2s'`.
- 일시 오류(연결 끊김, 교착 `40P01`, 직렬화 `40001`, 잠금 대기 초과 `55P03`)는 트랜잭션 전체를 롤백하고 100ms부터 5초까지 늘려 가며 재시도한다. 그 밖의 예외는 그 방을 멈춘다.
- 종료: `SmartLifecycle.stop(Runnable)`. 묶음 하나를 끝내고 나간다 (17장 시간 순서).
- **구현 (CHAT-97):**
  - 방 찾기: Redis에서 `room:{*}:chat`을 SCAN하고, Stream 마지막 ID가 `room_cursor`보다 앞선 방만 맡는다. DB의 행사 상태에 의존하지 않으므로 종료된 방도 남은 채팅까지 저장한다.
  - 임대: `room:{r}:lease:persister`를 `SET NX PX 3000`으로 잡고 1초마다 소유자 확인 후 연장한다. 값은 **획득마다 새로 발급한 토큰**이라, 임대가 만료된 사이 같은 Worker가 다시 획득해도 이전 획득의 늦은 연장·반납이 새 임대를 건드리지 않는다. 연장은 방 탐색·질문 분류와 같은 기본 스케줄러가 아닌 **전용 스케줄러**에서 실행한다. 연장에 실패하거나 커서 UPDATE가 0행이면 그 방 처리를 멈춘다. 새 채팅이 10초 동안 없으면 임대를 반납하고, 새 채팅이 생기면 다시 맡는다.
  - 읽기: 위 의사 코드의 `XREAD ... BLOCK 200` 대신 **BLOCK 없이 읽고, 비어 있으면 200ms 쉰 뒤** 다시 읽는다. 방마다 블로킹 명령이 Redis 연결을 따로 점유하지 않게 하려는 것이며, 저장 지연 상한은 같다.
  - 판정: 새로 저장된 채팅(재전송으로 건너뛴 채팅 제외)을 같은 트랜잭션에서 `PersistedChatHandler` Bean들에 `seq` 순으로 넘긴다. 선착순 판정(PRIZE-07)은 이 처리기로 연결한다.
  - 오류 (CHAT-11): 일시 오류는 묶음 전체를 롤백하고 100ms부터 두 배씩 최대 5초까지 늘려 같은 위치부터 다시 시도한다. 일시 오류는 Spring의 일시·연결·트랜잭션 예외와, 원인 `SQLException`의 SQLState `40001`·`40P01`·`55P03`·`57014`·`08xxx`로 판정한다(Spring 기본 변환기는 `55P03`을 분류하지 못한다). 판정 처리기는 `RetryableBatchException`으로 재시도를 요청할 수 있다. 선착순 판정의 쿠폰 만료 경합·배정 경합·당첨 수 조건부 갱신 실패(EVT-41)가 이 예외를 쓴다. 그 밖의 예외(순번 충돌 등 제약 위반, 저장할 수 없는 레코드, 예상하지 못한 오류)는 커서를 옮기지 않고 그 방 처리를 멈추며, 이 Worker는 재시작 전까지 그 방을 다시 맡지 않는다. 데이터 복구는 10.1 런북(OPS-02)을 따른다.
  - 경보 (CHAT-11): 멈출 때와 재시도가 30초 넘게 이어질 때 `[경보]` 오류 로그를 남긴다. 연속 실패 시간은 방별로 기록해, 연결 오류로 임대를 잃고 다시 맡아도 이어서 세며 저장에 성공하면 초기화한다. 경보 판정은 방 조회 주기마다 따로 해서 Redis 장애로 방을 다시 맡지 못하는 동안에도 경보가 나고, 방 조회 자체가 계속 실패해도 경보한다. 다른 Persister가 저장을 끝내 밀린 채팅이 없어진 방의 실패 기록은 방 조회 때 지운다. Micrometer 지표: `qkok.persister.rooms.halted`(멈춘 방 수), `qkok.persister.batch`(실제로 저장한 묶음의 처리 시간, p99), `qkok.persister.poll.idle`(새 채팅이 없던 조회), `qkok.persister.batch.fenced`(펜싱으로 멈춘 묶음), `qkok.persister.batch.retries`, `qkok.persister.batch.retry.alerts`(재시도 경보), `qkok.persister.rooms.halts`. 수집·알림 연결은 OPS-13.

### 16.3 선착순 판정 (16.2의 트랜잭션 안)

**즉시 시작 [확정 요구, 구현안 추천]:** 호스트 요청에서 행사 행을 `FOR SHARE`로 잠가 `LIVE`를 확인한 다음 경품 행을 잠그고 해당 선착순이 `SCHEDULED`인지 재확인한다(16.11). 같은 경품 행 잠금 아래 유효 미배정 재고가 0개면 시작을 거절하고 재고 부족을 표시한다. 양수면 `min(capacity, 가용 재고)`를 상한으로 정한다. Redis `TIME`으로 채팅 접수와 같은 시계의 현재 경계를 읽고 `opens_at`·`effective_capacity`·`OPEN`을 함께 커밋한다. 커밋 뒤 시작 상태를 방 UI에 전파한다. 중복 시작 요청은 저장된 경계와 상한을 유지한다. OPEN 중 쿠폰 등록·삭제도 같은 경품 행 잠금 아래 거절한다. 행사 종료 시 커밋한 당첨을 보존한다. 경품 단독 취소는 추후 구현이다. 접수 시각이 시작 경계와 같은 마이크로초에 걸린 경우에는 실제 접수 순서로 구분해야 하며, DB의 랜덤 전용 cutoff_seq는 유지한다. 시작 시 Redis 순번을 시각과 같이 읽어 경계를 구분하는 방안은 [구현 검토]다.
```sql
-- lock the prepared or open row to serialize with the start button transaction
SELECT id, capacity, effective_capacity, winner_count, opens_at, status, coalesce(lineage_id, id) AS lineage
  FROM giveaways
 WHERE chat_room_id = :r AND type = 'FIRST_COME' AND status IN ('SCHEDULED', 'OPEN')
   FOR UPDATE;
```
```text
if none or status <> 'OPEN': done
lineage   = g.lineage                              -- from the SELECT above
remainingSlots = effective_capacity - winner_count
availableCount = count eligible AVAILABLE, unassigned, unexpired coupons for :g under the giveaway lock
remaining = min(remainingSlots, availableCount)
eligible  = inserted rows in chat_seq order where received_at >= opens_at
            keep only the first row per user
            drop the host (read inside this transaction, no cache):
              SELECT host_id FROM chat_rooms WHERE id = :r
            drop users who already won anywhere in the same lineage:
              SELECT w.user_id FROM giveaway_winners w JOIN giveaways g2 ON g2.id = w.giveaway_id
               WHERE coalesce(g2.lineage_id, g2.id) = :lineage AND w.user_id = ANY(:users)
winners   = first `remaining` rows of eligible
for i, w in winners:                                    -- rank = winner_count + i + 1
    INSERT INTO giveaway_winners (giveaway_id, user_id, win_rank, status)
          VALUES (:g, w.user, :rank, 'ASSIGNED') RETURNING id
    assignCouponOrRollback(winnerId)                    -- 16.5, same transaction
    INSERT INTO notifications (user_id, event_id, type, ref_id, payload, due_at, push_status)
         VALUES (w.user, :r, 'WON', winnerId, :payload, now(), 'PENDING')
```
```sql
-- close = effective capacity reached OR no eligible coupon remains after assignment
-- run if k > 0 or close; recheck available stock under the same lock
UPDATE giveaways
   SET winner_count = winner_count + :k,
       status   = CASE WHEN :close THEN 'CLOSED' ELSE 'OPEN' END,
       ended_at = CASE WHEN :close THEN now() END
 WHERE id = :g AND status = 'OPEN' AND winner_count + :k <= effective_capacity; -- 1 row or roll back
```
- [추후 구현] 자리가 찬 바로 그 묶음의 남은 유효 응모자에게 개인 UI `ENTRY_RESULT(CLOSED)`를 제공하는 원문 계약을 보존한다(DB 기록 없음). 개인 전달 방식 [미정]. MVP에서는 방 `GIVEAWAY_CLOSED`와 본인 결과 조회를 사용한다.
- 묶음 안의 채팅이 모두 `opens_at` 전이면 당첨 갱신을 하지 않는다.
- 대체 경품을 만들 때(10.1) `lineage_id = coalesce(원래 경품.lineage_id, 원래 경품.id)`로 채운다.
- **구현 (EVT-41):** Persister의 `PersistedChatHandler`로 연결한 `FirstComeJudge`가 묶음 트랜잭션 안에서 판정한다. `effective_capacity` 컬럼 대신 `min(capacity − winner_count, 유효 재고)`를 쓰고(6.1), 같은 계열(`coalesce(lineage_id, id)`, V15)의 기존 당첨자를 제외한다. 당첨·쿠폰 배정·`WON`·`COUPON_ASSIGNED` 알림은 `CouponAwardService`가 같은 트랜잭션에 기록한다. 두 알림은 SQL 하나로 8.3 알림 종류별 `payload`를 채우고 `due_at = statement_timestamp()`, `push_status = PENDING`으로 넣어 Push Worker(NOTI-132)의 발송 대상이 된다(EVT-41, Codex 리뷰 반영). 쿠폰 코드·이미지는 담지 않는다. 시작 요청은 경품 행을 잠근 뒤 Redis 시각과 순번을 읽으므로, 시작보다 먼저 경품 행을 잠근 묶음의 채팅은 모두 경계 이전이 된다. 시작 전후는 시각이 아니라 `opens_seq`로 나눠, 시작 시각과 같은 마이크로초에 접수된 채팅도 실제 접수 순서로 구분한다(위 [구현 검토] 반영). 쿠폰 만료는 트랜잭션 시작 시각(`now()`)이 아니라 배정 시각(`clock_timestamp()`)으로 확인하고, 그 사이 만료로 배정할 쿠폰이 없으면 묶음 전체를 롤백해 다시 판정한다.

### 16.4 랜덤 마감과 추첨 (API 컨테이너·Worker)

**마감**
```text
1. Redis Lua 하나로 현재 순번과 Stream 위치를 함께 읽는다 (채팅 Lua가 INCR과 XADD를 한 번에 하므로 둘은 서로 맞는다):
2. UPDATE giveaways SET status = 'CLOSED', cutoff_seq = :seq, cutoff_stream_id = :streamId, ended_at = now()
    WHERE id = :g AND type = 'RANDOM' AND status = 'OPEN';      -- 0 rows: already closed → idempotent
3. 커밋 뒤 GIVEAWAY_CLOSED 방송, 추첨 작업 시작
```
```lua
-- KEYS[1] room:{r}:seq   KEYS[2] room:{r}:chat     (Redis 7: XINFO STREAM is allowed in scripts)
local seq = redis.call('GET', KEYS[1]) or '0'
local lastId = '0-0'
if redis.call('EXISTS', KEYS[2]) == 1 then
  local info = redis.call('XINFO', 'STREAM', KEYS[2])
  for i = 1, #info, 2 do
    if info[i] == 'last-generated-id' then lastId = info[i + 1] end
  end
end
return {seq, lastId}
```

**추첨 (워커의 추첨 스캐너, DB 상태가 곧 작업 목록이라 재시작해도 이어짐)**
```text
every 1s: SELECT id FROM giveaways WHERE type = 'RANDOM' AND status = 'CLOSED'
for each: try the draw transaction below (it re-checks readiness under the lock)
  ready = streamIdGte(room_cursor.last_stream_id, giveaway.cutoff_stream_id)   -- compare "ms-seq" as two numbers
  not ready → try again next round; not ready for 30s → alarm (keeps trying until DRAWN, CANCELLED or re-opened)
phase 2 only: host POST /draw calls the same transaction once (503 DRAW_NOT_READY if not ready); allowed after ENDED too
```
```sql
BEGIN;
SELECT * FROM giveaways WHERE id = :g FOR UPDATE;
-- status = 'DRAWN'                → already done: return success (idempotent)
-- type <> 'RANDOM' or status <> 'CLOSED' (OPEN after a recovery re-open, CANCELLED, ...) → stop the job, no draw
-- re-check readiness under the lock with THIS row's cutoff (it may have changed by a re-close):
SELECT last_stream_id FROM room_cursor WHERE chat_room_id = :r;
-- streamIdGte(last_stream_id, cutoff_stream_id) is false → ROLLBACK and retry later
-- frozen pool: everyone who chatted up to the cutoff, host excluded
INSERT INTO giveaway_entries (giveaway_id, user_id, pool_index)
SELECT :g, u.user_id, (row_number() OVER (ORDER BY u.user_id)) - 1
  FROM (SELECT DISTINCT m.user_id
          FROM chat_messages m
         WHERE m.chat_room_id = :r AND m.chat_seq <= :cutoff_seq
            AND NOT EXISTS (SELECT 1 FROM chat_rooms r
                             WHERE r.id = :r AND r.host_id = m.user_id)) u;
-- inside the locked transaction, count valid AVAILABLE coupons for :g
-- app: shuffle pool indexes with SecureRandom, take k = min(capacity, poolSize, availableCount)
-- for each pick (rank 1..k): INSERT giveaway_winners with ASSIGNED, assignCouponOrRollback, record 'WON'
UPDATE giveaways SET effective_capacity = :k, winner_count = :k, status = 'DRAWN'
 WHERE id = :g AND status = 'CLOSED';
COMMIT;
-- after commit: the Web Push worker can read notifications; provide GIVEAWAY_DRAWN to the room (state transport: 7.3)
```
- 정원 이하 후보 전원 당첨은 가용 쿠폰 수가 후보 수 이상인 경우에만 가능하다. 후보 또는 가용 재고가 0이면 당첨 없이 `DRAWN`. 실패 시 후보 스냅샷과 부분 당첨을 함께 롤백한다.
- 마감 순간 순번이 0(채팅이 하나도 없음)이면 `cutoff_seq = 0`, 대상 0명.
- **구현 (EVT-41):** 추첨 스캐너는 `persister` Worker의 `RandomDrawWorker`(1초 주기)다. 저장 경계는 C가 제공하는 `ChatPersistProgress.hasPersistedThrough`로 확인하고(`0-0`은 항상 준비됨), 30초 넘게 기다리면 경보 로그를 남긴다(OPS-13 연동 전). 후보 명단은 `giveaway_entries.seq`(사용자 ID 순 0부터)로 고정하고 `SecureRandom`으로 섞는다. 경품 하나의 실패는 다른 경품의 추첨을 막지 않는다. 마감된 경품은 50개씩 ID 순으로 이어서 조회하고 끝에 닿으면 처음부터 다시 보므로, 앞쪽 경품이 계속 저장을 기다려도 다른 방의 추첨이 밀리지 않는다.

### 16.5 쿠폰 배정

**잠금 규칙 (v1.2에서 유지):** 한 경품의 쿠폰 등록·배정·수정·삭제와 후속 구현의 재배정·무효는 모두 **경품 행을 먼저 `FOR UPDATE`로 잠가** 한 줄로 처리한다. 잠금 순서는 항상 **경품 → 당첨자 → 쿠폰**. 경품 잠금이 직렬화하므로 `SKIP LOCKED`는 쓰지 않고, 그래서 `win_rank` 순서대로 배정된다. 선착순 판정(16.3)과 랜덤 추첨(16.4)은 이미 경품 행을 잠근 상태에서 호출한다.

**MVP · 당첨과 지급의 합동 트랜잭션**

```sql
-- assignCouponOrRollback(winnerId): caller holds the giveaway lock and inserted the winner in this transaction
SELECT id FROM coupons
 WHERE giveaway_id = :g AND status = 'AVAILABLE' AND winner_id IS NULL
   AND (expires_at IS NULL OR expires_at > :award_at)
 ORDER BY id LIMIT 1
 FOR UPDATE;
-- if no row: no winner may be committed. An unexpected failure rolls back the caller's transaction.
UPDATE coupons
   SET status = 'ASSIGNED', winner_id = :winnerId, assigned_at = :award_at
 WHERE id = :couponId AND giveaway_id = :g AND status = 'AVAILABLE' AND winner_id IS NULL;
-- exactly one row, otherwise rollback. Record COUPON_ASSIGNED and WON before the same commit.
```

- 쿠폰 등록·삭제는 확정 판정과 동일한 경품 행 잠금에서 경품과 쿠폰 상태를 다시 확인한다. 선착순이 OPEN이면 추가·삭제를 거절한다. 랜덤 추첨은 같은 경품 행 잠금으로 편집과 직렬화한다. 사용 가능한 재고는 해당 경품의 유효한 미배정 쿠폰이다.
- S3 객체를 먼저 올린 뒤 DB가 등록을 거절하면 해당 미등록 객체의 회수 경로를 적용한다. 실패 재처리 방식은 운영 구현에서 결정한다.

**추후 구현 · 지급 대기·재배정·호스트 무효·수동 지급**

원문의 대기당첨자 흐름을 보존한다. 아래 후속 SQL의 assignCoupon은 이미 지급 대기 상태인 당첨자에게 쿠폰이 없으면 대기를 유지하는 별도 동작이다. MVP의 assignCouponOrRollback은 당첨 중 쿠폰 배정 실패를 롤백한다.

```sql
-- assignCoupon(winnerId): inside the caller's transaction, giveaway row already locked
SELECT id FROM coupons
 WHERE giveaway_id = :g AND status = 'AVAILABLE'
 ORDER BY id LIMIT 1
   FOR UPDATE;
-- found (each UPDATE must affect exactly 1 row, else roll back):
UPDATE giveaway_winners SET status = 'ASSIGNED' WHERE id = :winnerId AND status = 'COUPON_PENDING';
UPDATE coupons SET status = 'ASSIGNED', winner_id = :winnerId, assigned_at = now()
 WHERE id = :couponId AND status = 'AVAILABLE';
-- on successful assignment: INSERT notifications (user_id, event_id, type, ref_id, payload, due_at, push_status)
--     VALUES (:winnerUser, :room, 'COUPON_ASSIGNED', :couponId, :payload, now(), 'PENDING')
-- not found: winner stays COUPON_PENDING; no COUPON_ASSIGNED notification
```
**재배정** (원문: 쿠폰 등록 뒤 순위순 자동 배정, 무효 처리 뒤, "다시 배정" 버튼. 3.2 참조)
```sql
BEGIN;
SELECT id FROM giveaways WHERE id = :g FOR UPDATE;
SELECT id FROM giveaway_winners
 WHERE giveaway_id = :g AND status = 'COUPON_PENDING'
 ORDER BY win_rank LIMIT 1
   FOR UPDATE;
-- for the FIRST pending winner only (LIMIT 1): assignCoupon(id)
COMMIT;   -- Web Push worker reads the committed COUPON_ASSIGNED notification
-- repeat the whole transaction while a pending winner and an AVAILABLE coupon remain
```
- **한 트랜잭션에 당첨자 한 명.** 경품 행을 오래 잡지 않아 Persister 판정(같은 경품 행을 잠금)이 기다리지 않는다.
**무효 처리**
```sql
BEGIN;
SELECT id FROM giveaways WHERE id = :g FOR UPDATE;                 -- 1) giveaway
SELECT winner_id, status FROM coupons WHERE id = :c;               -- read (giveaway lock serializes)
-- if winner_id is not null:
SELECT status FROM giveaway_winners WHERE id = :w FOR UPDATE;      -- 2) winner; CLAIMED → 409
SELECT 1 FROM coupons WHERE id = :c FOR UPDATE;                    -- 3) coupon
UPDATE coupons SET status = 'VOID', voided_winner_id = winner_id, winner_id = NULL, void_reason = :reason
 WHERE id = :c AND status IN ('AVAILABLE', 'ASSIGNED');
UPDATE giveaway_winners SET status = 'COUPON_PENDING' WHERE id = :w AND status = 'ASSIGNED';
-- assignCoupon(:w)
COMMIT;
```
- 쿠폰 수정·삭제도 경품 행을 먼저 잠그고 `status = 'AVAILABLE'`일 때만 한다 (영향 행 0이면 409).
- 쿠폰을 못 찾았을 때 잠금 경쟁과 재고 소진을 구분해야 하면, 잠금 없이 `AVAILABLE` 개수를 세서 0보다 크면 잠시 뒤 다시 시도한다.
- 위의 대기자 순위순 배정·실패분 재시도·호스트 수동 지급은 [추후 구현]이다. 호스트가 개별 대상·시점을 지정하는 수동 지급은 자동 배정과 구별하고 권한·UI·대기 순위와의 관계는 [미정]이다.

### 16.6 질문 그룹 변경 (방 잠금)

자동 편입·답변 상태 변경·판별 실패 수동 판정(추후 구현)은 같은 방 잠금 틀을 따른다. 군집이나 이미 편입된 질문의 수동 관리와 실패 후보 판정은 구분한다.
```sql
BEGIN;  -- READ COMMITTED
SELECT pg_advisory_xact_lock(:roomId::bigint);   -- the only advisory lock key in this service = room id
-- re-read every row you are about to change, then change it
COMMIT;
```
- 잠금 뒤 **모든 대상(그룹, 질문)이 이 방(`chat_room_id = :roomId`)에 속하는지** 확인하고, 아니면 404. 방 ID는 요청의 대상 그룹·질문에서 잠금 전에 한 번 읽어 정하고, 잠금 뒤 다시 확인한다.
- 그룹 편입 뒤 영향받은 그룹마다 최초 대표를 유지하고 **질문자 수 재계산**을 한 번씩 한다.

**답변 시작과 완료**

1. 행사 잠금 뒤 행사 행의 공유 잠금을 먼저 획득한 다음 묶음 행을 갱신 잠금으로 읽어 소속과 호스트 권한을 확인한다.
2. 답변 시작은 `LIVE`에서만 허용한다. 요청한 묶음이 이미 답변 중이면 최초 시작 결과만 반환한다. `OPEN`이면 같은 행사의 기존 `ANSWERING`을 먼저 `ANSWERED`로 변경하고 요청한 묶음을 `ANSWERING`으로 바꾼다. 이전 완료와 새 시작은 같은 DB 시각을 쓴다. 권한이나 상태 검증에 실패하면 이전 묶음도 유지한다.
3. 같은 행사에서 원문·작성자가 일치하는 유효 질문의 작성자별로 `ANSWER_STARTED` 한 건을 저장한다. 삭제·제외된 질문은 빼고, 편입된 기존 질문도 포함한다. 묶음 ID, 8.3의 알림 내용과 발송 예정 시각을 기록하고 발송 상태는 `PENDING`으로 둔다. 실패하면 이전 묶음 완료와 새 묶음 시작, 알림 기록을 모두 롤백한다.
4. 수동 완료는 요청한 묶음에만 적용한다. 자동·수동 완료 뒤 재요청하면 최초 완료 시각을 반환한다. 완료한 묶음의 시작 요청과 시작 전 완료 요청은 409다.
5. 행사 종료 시 16.11에 따라 진행 중인 답변을 완료한다. 질문 편입도 행사 잠금 뒤 행사 행에 공유 잠금을 획득하고 최신 묶음 상태를 읽는다. 종료가 먼저 커밋되면 완료 묶음은 편입 후보에서 빠진다.

**판별 실패 후보 운영 처리**
후보 조회는 MVP에 포함한다. 호스트가 질문 여부를 직접 판정하는 기능은 [추후 구현 QA-20]이며 세부 권한은 미정이다.
- 호스트가 `UNVERIFIED` 후보를 열고 질문인지 수동으로 판정한다(8.2의 `/verify`). 판정은 방 잠금 아래 상태를 재확인하고 `PENDING_EMBED` 또는 `REJECTED`로 전이시킨다(6.4). LLM 장애 시 후보 목록에 `CANDIDATE`도 노출하는 원문 조회 정책과, `UNVERIFIED`에 대한 판정 계약을 구분한다.
- 호스트가 이미 편입된 질문을 수정·제외·복원하는 경로는 군집의 유효 질문과 대표·질문자 수 또는 벡터에 영향을 주므로 수동 군집 관리 제외 범위에 넣는다.

**대표 질문 유지**

자동 군집을 처음 만들 때 정한 대표 질문을 그대로 유지한다(16.8).

**질문자 수 재계산** (묶음·작업 끝에 그룹마다 한 번)
```sql
UPDATE question_groups g
   SET asker_count = (SELECT count(DISTINCT q.user_id)
                         FROM questions q
                        WHERE q.group_id = g.id)
 WHERE g.id = ANY(:affectedGroupIds);
```

### 16.7 채팅 삭제

[12/7 제외] 호스트의 채팅 삭제, `deleted_at`·`MESSAGE_DELETED`, 삭제 연동 질문 정리는 적용하지 않는다. Redis 도배 방지는 7.4·16.1, 보관 기한 삭제는 18장을 따른다.

### 16.8 질문 분류기 (워커)

**1단계: 저장된 채팅 등록 (Stream 컨슈머 그룹)**

- `classifier` 프로필의 워커가 현재 Redis에 있는 `room:{roomId}:chat` Stream을 1초마다 찾는다. 최초 소비 시 그룹 `classifier`를 `0-0`부터 시작해 이미 접수된 항목도 읽는다. 삭제된 Stream은 그룹 초기화 시 다시 만들지 않는다.
- 250ms 고정 지연으로 시작하는 한 실행에서 행사마다 한 차례씩 돌아가며 신규 항목과 재시도 대상을 각각 최대 200건 읽는다. 신규 또는 재시도 페이지가 꽉 찬 행사만 다음 순회에 남긴다. 최대 8회 순회 후 스케줄러에 제어를 돌려준다. 외부 모델 호출 한도와는 독립적이다.
- 페이지마다 순번별로 Stream ID를 모은다. 먼저 PostgreSQL의 행사 저장 커서를 읽고 전달된 순번에 해당하는 채팅 행만 일괄 조회한다. DB의 작성자와 내용으로 판별하고 후보는 순번순으로 함께 삽입한다. `chat_message_id` 고유 제약으로 중복을 막는다. OPS-04의 구간 복구와 달리 중간에 전달되지 않은 순번은 읽지 않는다.
- 저장된 행(제외 대상 포함) 또는 이미 커서가 지나간 빈 순번의 모든 전달 ID는 트랜잭션 커밋 뒤에만 `XACK`한다. 제약 위반은 롤백 후 개별 등록으로 격리한다. 미저장·실패 항목은 Redis 처리 대기 목록(PEL)에 남긴다.
- 담당 워커는 마지막 전달 후 250ms 이상 지난 항목부터 다시 확인한다. 다른 워커가 멈추면 10초마다 30초 이상 처리되지 않은 항목을 인계받는다. 두 경로 모두 `XPENDING IDLE`과 `XCLAIM`으로 200건씩 이어서 조회한다. [처리량 병목과 검증 결과](../design/qa-121-stream-throughput.md)
- 채팅 순번을 해석할 수 없는 항목은 Stream ID를 기록하고 `XACK`한다. 정상 순번의 미저장 항목은 전달 횟수로 폐기하지 않는다. 20회 이후에도 저장되지 않으면 경고를 남기고 재시도한다. 저장 지연이 길어져도 나중에 커밋된 질문을 처리할 수 있다.

**Redis 장애 시 저장된 채팅에서 후보 복구 (OPS-04)**

- Stream과 처리 대기 목록에서 사라진 채팅은 위의 자동 회수만으로 복원할 수 없다. 운영자는 `question-recovery` 단독 프로필로 행사 ID와 처음·마지막 채팅 순번을 지정한다. 두 끝을 포함하고 양의 정수만 허용한다. 생략 시 전체 조회하는 기본값은 없다.
- PostgreSQL의 해당 행사 `chat_messages`를 `chat_seq` 오름차순으로 최대 200건씩 읽고 페이지마다 커밋한다. 순번이 비어 있어도 마지막으로 읽은 순번을 기준으로 계속한다. 호스트·삭제된 채팅과 규칙 제외 대상을 건너뛰고, 명확한 질문은 `PENDING_EMBED`, 판별이 필요한 채팅은 `CANDIDATE`로 추가한다.
- 실시간 등록과 같은 행사 잠금과 `chat_message_id` 고유 제약을 사용한다. 기존 질문의 상태·묶음·시도 횟수는 보존한다. Redis Stream·PEL 및 채팅 저장 커서는 변경하지 않는다. 이후 AI 처리는 기존 분류 워커가 맡는다.
- 장애가 발생하면 같은 구간을 다시 실행할 수 있다. 조회한 뒤 늦게 커밋된 채팅은 저장 완료 후 해당 구간을 다시 확인한다. DB에도 없는 채팅은 복구할 수 없다. [실행 예시와 결과 확인](../design/ops-04-question-recovery.md)

**2단계 LLM 판별, 3단계 임베딩: 선점 → 호출 → 반영**

- GMS를 활성화한 `classifier`는 Redis 소비와 별도로 스케줄 조회가 끝난 뒤 250ms마다 PostgreSQL에서 실행 가능한 작업을 찾는다. 판별·임베딩 작업을 맡은 스레드가 편입 확인까지 끝내고 자리를 반환하면 같은 배정 스레드에 추가 조회를 요청한다. 아직 실행하지 않은 요청은 하나로 합친다. 벡터 복구 전용 작업은 추가 조회를 예약하지 않는다. Redis Stream이 정리돼도 DB에 등록된 후보·재시도·그룹 편입 대기를 이어서 처리한다.
- 판별·임베딩·재판정은 한 워커에서 동시에 최대 4회까지 호출한다. 설정값이 4보다 작으면 그 값을 함께 적용한다. 기존 설정 `QKOK_CLASSIFIER_AI_MAX_CONCURRENT_ROOMS`(기본 4, 1 이상)는 워커당 동시 실행 묶음 수를 지정한다. 한 자리에서 한 행사의 같은 단계 질문을 최대 5건 처리한다. 한 행사만 바쁘면 최대 4묶음을 동시에 호출한다. 워커를 여러 대 띄우면 각 워커에 한도가 적용되므로 GMS 호출 제한을 다시 확인한다.
- 매 배정 시 해당 워커에서 실행 중인 묶음 수가 가장 적은 행사부터 고른다. 동률이면 직전 행사 다음 ID부터 순환한다. 실행 중인 호출은 취소하지 않는다. 판별·임베딩 선점 시 행사 잠금을 즉시 얻지 못하면 건너뛴다. 재판정 계획과 반영은 배정 스레드 밖에서 짧은 행사 잠금을 사용한다. 두 행사가 충분한 작업을 가지고 함께 대기하면 기본 2자리씩, 한 행사가 4자리를 쓰던 중 새 행사가 오면 다음 빈자리를 새 행사에 배정한다.
- [GMS 실측](../design/qa-76-gms-question-models.md#동시-처리-한도)에서 행사 4개에 후보 5건씩을 동시에 등록하고 한도별로 6회 반복했다. 후보 등록 커밋부터 행사별 묶음 반영까지 p95는 한도 1·2·4에서 각각 13.62초·7.47초·3.59초였다. 네 행사를 함께 처리한 경우에만 24개 표본 모두 5초 이내에 끝나 기본값을 4로 정했다. 채팅 접수·저장·후보 등록을 포함한 전체 지연은 별도 검증한다.
- [단일 행사 후보 20건 시험](../design/qa-76-gms-question-models.md#한-행사에-후보-20건이-동시에-들어올-때)에서 기존 GMS 응답 시간을 재현했을 때, 후보 등록 완료부터 5건 단위 완료까지의 p95는 순차 처리 13.67초, 병렬 처리 4.33초였다. 실제 GMS 동시 호출과 채팅 접수부터의 부하별 p95 목표(4.3)는 별도 검증한다.

1. **선점.** 짧은 트랜잭션에서 행사 ID의 PostgreSQL advisory lock을 잡습니다. 다른 작업이 선점한 질문과 현재 버전의 임베딩을 저장한 질문을 건너뛰고 실행할 질문을 ID 순서로 고릅니다. 묶음마다 새 UUID와 30초 만료 시각을 기록하고 시도 횟수를 올립니다. 실행기가 작업을 거절하면 해당 토큰의 작업권을 풀고 시도 횟수를 되돌립니다. 만료된 작업이 시도 한도를 다 썼다면 단계에 맞는 실패 상태를 기록합니다.
2. **호출.** 잠금과 트랜잭션을 끝낸 뒤 AI를 호출합니다. 최초 호출과 모든 분할 호출은 **선점 시작부터 25초**의 전체 한도를 공유합니다. 개별 호출은 LLM 20초 또는 임베딩 10초와 남은 시간 중 짧은 제한을 적용합니다. 작업권 만료까지 남긴 5초는 결과 저장에 사용합니다.
3. **반영.** 짧은 행사 잠금 안에서 질문 ID, 작업 토큰, 내용 버전, 처리 단계, DB 기준 만료 시각이 모두 일치하는 항목만 갱신합니다. 저장이 허용된 작업권을 같은 트랜잭션에서 해제하고 결과와 다음 단계를 반영합니다. 선점이 만료되거나 새 토큰을 발급받은 질문, 버전 또는 단계가 달라진 질문의 결과는 건너뜁니다.
4. **실패와 마감.** 일시 오류·응답 형식 오류는 `2^attempts초(최대 60초)` 뒤 재시도합니다. LLM 3회 실패는 `UNVERIFIED`, 임베딩 5회 실패는 `FAILED`로 전환합니다. 분리 가능한 400 오류에만 묶음을 절반씩 나눕니다. 마감이 오면 확인된 항목은 유효한 작업권 아래 반영하고, 호출을 시작하지 못한 하위 묶음은 더 작은 묶음으로 넘깁니다. 해당 항목의 이번 선점 횟수는 되돌립니다. 실제 호출이 타임아웃된 항목에는 일시 오류를 적용합니다.

**선택적 의미 재판정 (QA-127)**

- 기존 small 행사는 아래 규칙으로만 편입한다. large 행사는 상위 세 묶음 중 최고 구성원 유사도가 0.35 이상이고 대표가 유효한 후보를 고른다. 구성원 중 하나라도 질문과 조건·대상·방향이 충돌하면 해당 후보는 규칙과 재판정에서 모두 제외한다.
- [구현, QA-153] large 행사에서 한쪽에만 ‘어제·오늘·내일’ 중 하나가 있고 나머지 조건이 같으면 해당 묶음은 의미 재판정으로만 편입할 수 있다. 모든 구성원을 검사한다. 명시한 날짜가 다르거나 다른 조건·대상·방향이 충돌하면 재판정에서도 제외한다. [시연 재현 및 검증](../troubleshooting/question-day-context.md)
- 규칙으로 편입이 확정되면 즉시 사용한다. 미확정이고 적격 후보가 있을 때만 마스킹한 질문과 대표 1~3건을 GPT-4o mini에 보낸다. 한 행사에서 순서대로 최대 20건을 계획하고 재판정 대상을 5건씩 나눠 병렬 요청한다. 30초 작업권, 선점부터 대기·분할 포함 25초, 호출당 최대 10초다. 외부 호출 중 DB 잠금은 해제한다.
- 반영 전 작업 토큰·만료·질문 순서·내용 버전·벡터를 검증한다. 앞선 질문을 반영한 뒤 후보를 다시 읽는다. 규칙으로 확정되지 않으면 요청 당시 후보의 부분집합에 여전히 속한 동일 대표를 선택한 경우에만 합친다. 답변을 마친 묶음은 편입 대상에서 제외한다.
- [QA-184] large 행사에서는 발표 자료·슬라이드·PPT를 받는 경로를 묻는 장소·방법·링크 표현을 의미 재판정 후보로 허용한다. 서로 의도가 다르면 자동 편입하지 않는다. 재판정은 질문의 대상과 필요한 정보를 함께 비교하며, 같은 자료나 방송을 얻는 경로를 한 번에 안내할 수 있는지 확인한다. 자료 제공 여부, 게시 시각, 종이 배부와 다운로드, 날짜·회차 충돌은 구분한다. 점수 기준과 small 행사 처리는 유지한다.
- 확정된 묶음을 기준으로 계획한다. 같은 구간에서 적격 후보가 없던 앞 질문은 새 주제로 미리 비교할 수 있지만 AI 응답을 기다리는 질문은 임시 대표로 삼지 않는다. 반영할 때는 실제 묶음만 사용한다. 반영 시 새 비교가 필요하거나 요청에 없던 후보가 생겼거나 선택한 대표가 사라져 다른 후보가 남으면 그 질문부터 순서대로 다음 순회에서 다시 계획한다. 앞에서 확정한 결과만 커밋하고 저장된 벡터를 재사용한다.
- 적격 후보가 없거나 유효한 응답이 0이거나 호출·형식 오류로 편입 근거가 없으면 새 묶음을 만든다. 호출 전 보류와 재계획은 새 묶음을 만들지 않는다. 작업권·내용 버전이 바뀐 결과는 폐기한다. 커밋 뒤 원문 없이 판단 사유와 최근접 후보 상태를 집계한다. [재판정 설계](../design/qa-127-semantic-review.md) · [순서별 실측](../troubleshooting/question-clustering.md#같은-질문이-한꺼번에-들어올-때)

**GMS 프로필**
| 항목 | 설정 |
| --- | --- |
| 기존 / 신규 행사 | `oai-te3s-1536-sym-v1` / `oai-te3l-1536-sym-v1` |
| 임베딩 모델 / 차원 | `text-embedding-3-small` / `text-embedding-3-large`, 모두 1,536차원. 응답 모델명도 검증 |
| 전처리 | NFKC 정규화 → URL 제거 → 같은 자모 3번 이상 반복은 1번으로(ㅋㅋㅋ→ㅋ) → 개인정보 마스킹(전화번호·이메일·6자리 이상 숫자) → 앞뒤 공백 제거 |
| 기준값 | 최근접·대표 기본 0.80·0.70, 공통 표현 0.60·0.55, 지정 대상 0.45·0.45, 최소 격차 0.03 |
| LLM 판별 모델 | OpenAI `gpt-4o-mini` |
| LLM 요청 | 시스템: "다음은 라이브 방송 채팅이다. 각 항목이 호스트에게 답을 바라는 질문이나 요청이면 true, 감탄·인사·응원·시청자끼리의 대화면 false." 사용자: `[{"id": 1, "text": "..."}, ...]` (최대 5건). 입력 건수와 1부터 시작하는 ID를 각각 한 번 반환하라고 지시 |
| LLM 응답 (구조화 출력) | `{"results": [{"id": 1, "isQuestion": true}, ...]}`. 개수·id가 요청과 다르면 그 묶음 전체를 실패로 처리 |
| 임베딩 요청·검증 | 최대 5건. 0부터 시작하는 입력 위치마다 결과 1개, 유한한 1,536차원 값과 영벡터 여부를 검증 |
| 로컬·테스트 | `local` 프로필에서 가짜 구현 (규칙만, 해시 기반 고정 벡터). GMS 연동 통합 테스트에는 테스트용 HTTP 서버와 pgvector PostgreSQL 사용 |

**3단계 그룹 편입 (벡터 저장 후 별도 트랜잭션)**

- 임베딩 응답은 작업권을 검증한 뒤 벡터·프로필·내용 버전을 저장하고 `PENDING_EMBED`에 둔다. 저장 직후 워커가 중단돼도 스케줄러는 저장한 벡터부터 이어서 처리한다.
- 행사 잠금 안에서 제외·재시도 대기 중인 행을 뺀 `CANDIDATE`와 `PENDING_EMBED`를 질문 ID 순으로 small은 최대 5건, large는 최대 20건 잠근다. 앞선 질문의 판별이나 벡터가 준비되지 않았으면 거기서 멈춘다. 뒤 질문의 벡터는 다음 편입 때 재사용한다. 질문 ID는 DB 등록 순서이며 Redis 재전달이나 실패 후 재시도에 따라 채팅 순번과 달라질 수 있다.
- 각 질문의 그룹 선택·생성, `GROUPED` 전환, 질문자 수 갱신을 같은 트랜잭션에 반영한다. 최초 편입 질문을 대표로 유지한다.
- 같은 행사의 `OPEN`·`ANSWERING` 그룹만 비교한다. 제외되지 않은 `GROUPED` 질문 중 현재 프로필·내용 버전과 일치하는 벡터의 코사인 유사도 최댓값을 그룹 점수로 사용한다. 점수 내림차순, 그룹 ID 오름차순으로 최대 네 그룹을 읽는다.
- 상위 세 그룹의 대표를 순서대로 확인한다. 대표 원문이나 유효 벡터가 없으면 해당 그룹을 선택하지 않는다. 모델 입력과 같은 NFKC 정규화·URL 제거·반복 자모 정리 후 비교용 문장에서는 개인정보를 공백으로 바꾼다. 이어서 소문자와 공백을 정리한 뒤 순번, 이동 방향, 동의 표현을 통일한다. 한 대상에 붙은 독립된 시간·참여 방식 등 수식어는 순서와 반복을 무시한다. ‘온라인 1세션’과 ‘1세션 온라인’의 답은 같다. 숫자와 단위는 함께 비교하며, 여러 숫자나 방향·행위가 있으면 순서를 보존해 ‘1층에서 2층’과 반대 경로를 구분한다. 예를 들어 ‘첫 번째 세션’과 ‘1부 시작’, ‘참여 비용’과 ‘참가비’를 비교할 수 있다. 저장 원문·GMS 입력·벡터 프로필은 유지한다.
- 회차를 비교할 때 ‘2부는 몇 시’와 ‘2부 시작’처럼 조사만 달라진 순번은 같은 세션으로 인식한다. ‘다음 발표’처럼 상대적인 순서를 특정 회차로 추정하지 않는다. [회차 비교 사례](../troubleshooting/question-session-particles.md)
- 규칙에 의한 자동 편입에서는 숫자·시점·대상·방향 등 조건 목록이 다르거나 양쪽에서 찾은 지정 대상 목록이 모두 비어 있지 않고 서로 다르면 해당 후보를 제외한다. 서로 다른 질문 유형이 확인돼도 제외한다. 단, 양쪽 모두 쿠폰 한 종류만 인식되고 수령을 명시한 경우에는 수령 장소와 방법을 기본 점수로만 비교한다. 발급 절차·대상자·기한은 이 예외에 포함하지 않는다.
- 충돌하지 않는 첫 후보에 다음 세 기준 중 하나를 적용한다. 최근접·대표 유사도 기본 하한은 0.80·0.70이다. 같은 유형이 확인되고 상투 표현 제거 후 연속 두 글자가 공통이면 0.60·0.55, 같은 유형에 지정 대상이 정확히 하나씩 일치하면 0.45·0.45를 허용한다. 세션은 추가 조건이 있어야 마지막 기준을 적용한다. 유형을 모르면 기본 하한을 쓴다. 모두 미달하면 하위 후보로 바꾸지 않는다.
- 다음 비충돌 후보와의 점수 차가 0.03 미만이면 규칙으로 확정하지 않는다. small은 새 그룹을 만들고 large는 적격 후보가 있을 때 재판정한다. 네 번째 후보는 제외 규칙을 적용하지 않고 격차 확인에만 사용한다. 비교할 차순위가 없으면 격차 검사를 생략한다. [편입 설계](../design/qa-122-question-clustering.md) · [판정 사례와 실제 GMS 평가](../troubleshooting/question-clustering.md#qa-122-규칙과-평가-절차)
- OPS-05 군집 평가는 빈 행사에서 시작한다. 입력을 순차 등록하고 운영 편입 SQL이 생성한 묶음만 이후 질문의 후보로 쓴다. 판정에 정답 라벨을 제공하지 않는다. 같은 행사 내 질문 쌍 및 편입 건 각각의 정밀도·재현율을 기록한다. 편입 정밀도 목표는 95%다. 임베딩 호출 p95와 Redis 접수부터 묶음 반영까지의 p95(평상시 5초·대규모 10초)를 분리하고, GPT 판별 비중과 행사 수·순서를 명시한다. [평가 실행 방법](../../scripts/question-evaluation/README.md#qa-122-워커-군집화-평가)
```text
no eligible match → create a new group (representative = this question, representative_text = its text)
eligible match → join the selected group
set stage = GROUPED, group_id, joined_at = now(), match_similarity
if joined group is ANSWERING → retain ANSWERING in the member's question view
phase 2 only: same-group ANSWER_STARTED for a late join (ON CONFLICT DO NOTHING)
recompute asker_count for the affected group in the same transaction
```

### 16.9 푸시 발송기 (워커)

```sql
-- every 500ms: claim (short transaction)
UPDATE notifications
   SET push_attempts = push_attempts + 1, push_claim_token = :token,
       push_lease_until = now() + interval '30 seconds'
 WHERE id IN (SELECT id FROM notifications
                WHERE push_status = 'PENDING' AND due_at <= now()
                 AND (push_lease_until IS NULL OR push_lease_until < now())
               ORDER BY due_at LIMIT :freeSlots          -- only as many as can be sent right now (max 10)
                 FOR UPDATE SKIP LOCKED)
RETURNING id, user_id, payload, push_attempts;
```
```text
send outside the transaction on a pool of 10 parallel slots; one notification = all subscriptions of the user
in parallel, each with a 10s timeout → one notification finishes within ~10s, well inside the 30s lease
404 or 410 from the push service → DELETE that subscription
```
```sql
-- complete only my own valid claim
UPDATE notifications
   SET push_status = :result,                    -- 'SENT' (any success) / 'SKIPPED' (no subscription)
       push_claim_token = NULL, push_lease_until = NULL
 WHERE id = :id AND push_claim_token = :token AND push_status = 'PENDING';
-- failure: due_at = now() + 2^attempts seconds, claim cleared; push_attempts >= 3 → 'FAILED'
```
- 개인 WebSocket 수신 확인과 3초 fallback은 제거했다. `SENT`는 푸시 서비스 수락 결과이며 기기의 실제 표시와 구분한다. 구독이 없어 `SKIPPED`여도 알림 행을 내역에 남긴다.
- 푸시 본문: `{title, body, url, tag: notificationId}`. 쿠폰 정보·개인정보 없음.
- **[구현, NOTI-09]** 한 알림의 구독 중 하나라도 2xx면 `SENT`, 구독이 없거나 모두 404/410(구독 삭제)이면 `SKIPPED`, 그 밖의 실패(5xx, 429, 시간 초과)가 남으면 재시도한다. 암호화(RFC 8291 aes128gcm)와 VAPID 서명(ES256)은 JDK 기본 암호 기능으로 구현하고 RFC 8291 예시 값으로 검증한다. VAPID 키(`VAPID_PUBLIC_KEY`, `VAPID_PRIVATE_KEY`)가 없으면 Worker는 시작하되 발송하지 않고 경고를 남긴다. 링크는 답변 시작 `/events/{eventId}`, 당첨과 기프티콘 `/me/wins`. 구독 `endpoint`는 허용한 푸시 서비스 호스트(`qkok.push.allowed-endpoint-hosts`: FCM, Mozilla, Apple, `*.notify.windows.com`)의 https 기본 포트 주소만 등록하고, 발송 직전에도 다시 확인해 허용 밖이면 보내지 않고 구독을 지운다(SSRF 방지). 발송 대기는 전용 스레드(`push-worker`)에서 돌아 같은 Worker의 다른 스케줄 작업을 막지 않는다. 동시 발송은 최대 10건이고, 주기마다 빈 슬롯 수만큼만 선점하며 발송 완료를 기다리지 않는다. 404/410으로 구독을 지울 때는 보낼 때 읽은 구독(사용자, 키)이 그대로일 때만 지운다.
- **전달 보장은 "최소 한 번"**이다. 발송기가 보내고 완료를 기록하기 전에 죽으면 다시 보낼 수 있다. 같은 알림은 서비스 워커의 `tag = notificationId`와 클라이언트의 알림 ID 중복 제거로 한 번만 보인다.

### 16.10 전체 채팅 전파 (Batch Broadcasting)
**[확정]** 각 Chat Server는 같은 방 Stream을 자기 읽기 커서로 `XREAD`한다. 읽은 채팅을 일정 간격으로 묶어 자기 서버의 해당 방 WebSocket 구독자에게 전달한다. 500ms 최대 5건, 호스트 우선 선택, 사용자당 한 건 선택, 최신 우선 샘플링, `skipped` 표시, ticker 임대·최신 위치 인계는 제외한다. 정상 접수 채팅을 선별하거나 제외하지 않는다. Redis Pub/Sub, 공유 Consumer Group, DB 커밋 대기는 전파 경로에 포함하지 않는다.

**[구현 검토]**
- 배치 전송 주기·최대 전송 크기와 페이로드 외형. 크기 제한에 도달해도 남은 채팅을 어떻게 후속 묶음으로 보내는지 검토한다.
- Chat Server별 방 읽기 커서의 초기화·저장·진행 기준과 재시작·장애 후 복구 [추후 구현 CHAT-13]. 서버 읽기 위치, 전송 대기 묶음, 구독 승인 경계를 검토한다. REST 백필은 추후 구현에서 그 경계를 추가 검토한다.
- 실행·종료 시 Stream 삭제에 각 소비자의 처리 위치를 반영하는 안전 조건(16.11).
- 느린 Chat Server와 클라이언트의 역압(Backpressure), 큐·재동기화 방식.
- 수평 확장 시 Redis 읽기 요청·전송량·지연과 Persister·AI 처리에 미치는 영향.

**[구현, CHAT-02]** 노드는 자기 연결에서 처음 구독 승인한 방부터 읽기 시작한다. 같은 연결의 SUBSCRIBE는 서버에서 병렬로 처리되므로 방 구독과 개인 결과 구독이 모두 브로커에 등록된 뒤에 경계를 정한다. 개인 결과는 `convertAndSendToUser`가 아니라 세션별 실제 주소로 보내 그 연결이 닫혀도 같은 계정의 다른 탭으로 넘어가지 않게 한다. 커서는 그때 Stream의 마지막 ID이고 메모리에만 둔다(재시작하면 새로 구독한 시점부터 다시 시작). 브로커가 구독을 등록한 뒤(`afterMessageHandled`)에 커서를 잡고 순번 키와 최신 Stream 항목을 차례로 읽어 더 큰 순번을 `ROOM_JOINED.fromSeq`로 보낸다. 두 값이 모두 비면 저장 완료 순번을 사용한다. 그래서 `fromSeq`보다 큰 seq는 모두 구독 등록 뒤에 접수되어 커서 뒤에 있고, 그 묶음이 나갈 때 새 구독자는 이미 등록되어 있다. 역압, 방 읽기 중단(구독자 0명), 노드 재시작 중 누락 보충은 하지 않는다.

참여자 웹앱은 실제로 연 행사방을 사용자·행사 번호로 구분한다. 같은 행사의 내 질문과 경품 현황, 알림 목록과 당첨함을 오갈 때는 채팅 구독, 메시지와 읽던 위치를 유지한다. 홈으로 나가거나 다른 행사 또는 계정으로 이동하면 이전 구독을 닫는다. 이 화면 보관은 새 구독 이전의 채팅을 조회하는 기능과 구분한다.

**[구현, CHAT-205]** [입장 및 재연결 이력 설계](../design/chat-205-recent-messages.md) · 구독마다 Redis Stream을 최신순으로 최대 50건 읽은 뒤 PostgreSQL의 `room_cursor.last_chat_seq`를 확인한다. 저장 완료 위치 뒤쪽은 Stream에서 확보하고 남은 수만큼 경계와 저장 완료 위치 이하의 미삭제 채팅을 DB에서 채운다. 경계 이후에 들어온 채팅은 실시간 배치로만 처리한다. 이력 복원은 채팅을 다시 접수하거나 경품 응모·질문 분류를 다시 수행하지 않는다.

### 16.11 Stream 정리와 행사 종료

**ROOM-04 행사 종료** · [설계와 검증](../design/room-101-end-event.md)

1. JWT·CSRF를 검사한 뒤 행사 행을 `FOR NO KEY UPDATE`로 잠그고 호스트를 확인한다. 인증 누락·무효는 401, CSRF 오류나 호스트가 아닌 사용자는 403, 없는 행사는 404, 시작 전은 409 `INVALID_STATE`다. 실패 시 Redis와 경품을 변경하지 않는다. 이미 종료된 행사는 저장된 시각과 경계를 유지하고 Redis를 다시 호출하지 않는다.
2. **채팅 접수와 종료 경계(A·B)** · `accept_chat.lua`와 `end_chat.lua`는 같은 Redis의 `room:{r}:chat`과 `room:{r}:ended`를 공유한다. 종료 Lua는 `XINFO STREAM`의 `last-generated-id`를 읽고 `SET room:{r}:ended 1 NX`를 한 번에 실행한다. Stream이 없으면 `0-0`을 쓰며, 모든 메시지가 trim된 경우에도 마지막 발급 ID를 쓴다. 종료보다 먼저 성공한 접수까지가 저장·분류·전파 대상이다. 이후 신규 접수는 순번 증가와 `XADD` 전에 거절한다. 기존 접수 결과를 돌려주는 재전송 규칙은 CHAT-08에 따른다.
3. **DB 반영과 경품 종료(B·C)** · V9의 `chat_rooms.end_stream_id`에 경계를 저장하고 `LIVE → ENDED`, V8 트리거의 진행 답변 자동 완료와 해당 행사의 `SCHEDULED`·`OPEN → CANCELLED`를 한 트랜잭션에서 같은 종료 시각으로 처리한다. 확정된 당첨·쿠폰·알림과 `CLOSED`·`DRAWN`·`CANCELLED`는 유지한다. 마감된 랜덤 경품은 기존 마감 경계까지 저장을 확인한 뒤 추첨한다.
4. **경합 시 잠금 순서(B·C)** · 행사와 경품을 모두 잠그는 경로는 행사 먼저, 경품 다음 순서를 지킨다. 경품 생성·시작은 같은 트랜잭션에서 행사 행을 `FOR SHARE`로 잠그고 `LIVE`를 확인한다. 선착순 판정과 마감은 경품 행 잠금 뒤 `OPEN`을 재확인하거나 조건부 갱신의 영향 행 수를 검사한다. 먼저 마감한 경품은 행사 종료가 덮어쓰지 않는다. 행사 종료가 먼저 취소한 경품에는 신규 당첨·배정·알림을 만들지 않는다.
5. **실패와 정리** · Redis 응답이 불확실하면 503을 반환한다. DB 실패 시 행사와 경품 변경을 함께 롤백하되 Redis 차단은 해제하지 않는다. 같은 종료 요청을 재시도한다. 종료 API는 Stream과 순번을 삭제하지 않는다. CHAT-10은 DB 종료와 모든 소비자의 처리 완료를 확인한 뒤 정리한다. 화면의 `EVENT_ENDED` 전달은 커밋 이후로 한정하며 구체적인 전송 방식은 7.3에서 결정한다.

**기존 처리 위치와 추가 검토.** Persister `room_cursor`와 AI Consumer Group의 last-delivered-id·PEL은 기존 방식으로 계속 반영한다. 행사 중 `XTRIM` 및 종료 후 `DEL`의 안전 조건에는 관련 Chat Server의 처리 위치도 고려한다. 기존 두 소비자 조건만으로 채팅 전파에 필요한 데이터까지 지울 수 있다고 보지 않는다. 아래는 기존 정리 절차에 검토 지점을 표시한 것으로, 서버 진행 위치의 수집·정리 반영 기준과 지연·중단 서버 및 재시작의 처리 방식은 [구현 검토]다.

- **구현 (CHAT-10, #138):** Persister Worker의 `ChatStreamCleanupWorker`가 `qkok.stream-cleanup.interval`(10초)마다 `room:{r}:chat`·`room:{r}:ended` 키를 찾아 방마다 Lua 하나로 판정·정리한다. 진행 중 행사는 `min(Persister 커서, 분류기 last-delivered-id, 분류기 PEL 가장 앞 ID, Redis 현재 시각 − Chat 보관 여유 시간)`을 `XTRIM MINID`로 남기고 그보다 오래된 채팅만 지운다. Chat 서버(CHAT-130)는 방별 읽기 위치를 노드 메모리에만 두므로 노드 위치 대신 접수 시각(Stream ID의 ms) 기준 여유 시간 `qkok.stream-cleanup.chat-retention`(60초)으로 전파 중인 채팅을 보호한다. 그보다 오래 뒤처진 노드는 지워진 채팅을 건너뛴다(이전 메시지 보충은 추후 구현). 종료 행사는 DB `ENDED`·`end_stream_id`와 Redis 종료 표시가 있고, 커서·분류기 전달 위치가 경계 이상이며 처리 대기 0건이고 경계 접수 시각에서 여유 시간이 지났을 때 Stream을 `DEL`한다. 이후 순번과 종료 표시에 `qkok.stream-cleanup.ended-key-ttl`(7일)을 건다(이미 만료가 있으면 늘리지 않음). 채팅 없이 끝난 행사는 키 만료만 건다. 분류기 Consumer Group이 없으면 처음부터 읽을 수 있으므로 지우지 않는다. Stream이 없어도 Persister 커서가 종료 경계에 못 미쳤으면(유실) 만료를 걸지 않고 바로 경보를 낸다. DB는 `ENDED`인데 종료 경계(`end_stream_id`)나 Redis 종료 표시가 없으면 저장·분류가 끝난 앞부분만 줄이고 삭제를 보류한다. 종료 행사 정리가 `qkok.stream-cleanup.alert-after`(10분) 넘게 막히면 그 시간마다 `[경보]` 오류 로그와 지표 `qkok.stream-cleanup.alerts`를 남긴다. `ended-key-ttl`은 Chat 노드의 LIVE 캐시(1분)와 재전송 창보다 넉넉한 10분 미만이면 시작을 거절한다.


```text
every 10s (worker), per live room:
  cursor   = room_cursor.last_stream_id
  pending  = XPENDING room:{r}:chat classifier  → smallest pending id (if any)
  lastDel  = XINFO GROUPS → classifier last-delivered-id
  priorBoundary = min(cursor, pending smallest, lastDel)
  determine safe <= priorBoundary using the relevant Chat Server progress (implementation review)
  XTRIM room:{r}:chat MINID <safe>        -- keeps entries >= safe; only after safety conditions are met
on POST /api/events/{id}/end (API)
  begin transaction, lock room FOR NO KEY UPDATE, check host
  if ENDED return stored result, reject other non-LIVE states
  Redis Lua reads last-generated-id (0-0 for a missing stream) and sets room:{r}:ended to 1 atomically
  UPDATE chat_rooms SET status = 'ENDED', ended_at = clock_timestamp(), end_stream_id = :boundary
      WHERE id = :r AND status = 'LIVE' RETURNING ended_at
  The V8 trigger completes the active answer at the same ended_at (16.6).
  UPDATE giveaways SET status = 'CANCELLED', ended_at = :ended_at
      WHERE chat_room_id = :r AND status IN ('SCHEDULED', 'OPEN')
  commit before notifying clients (state transport pending, 7.3)
then (worker, every 10s):
  only for rooms with status = ENDED in DB and the Redis ended flag present
  wait until streamIdGte(cursor, end_stream_id) and classifier lag = 0 and pending = 0 (alarm after 10 min)
   check the relevant Chat Server progress against end_stream_id (deletion criteria: implementation review)
   DEL room:{r}:chat                     -- after both the existing and the Chat Server safety conditions are met
  EXPIRE room:{r}:seq 7d, EXPIRE room:{r}:ended 7d   -- never DEL seq while the ended flag may be needed
  (both expire together after 7 days; by then every node has long seen ENDED, so nothing can recreate them)
```

### 16.12 Redis 장애 복구 도구

- **대체 경품의 쿠폰 이관 [확정]** 장애 전에 확정된 당첨·배정은 기존 경품에 남긴다. 이전 경품과 준비 중인 대체 경품을 일정한 순서로 잠그고, 유효·미배정 쿠폰의 경품 연결만 한 DB 트랜잭션에서 바꾼다. 대체 경품에서는 쿠폰을 이관한 뒤에 시작한다. 코드와 S3 이미지는 재등록하지 않는다. 이관을 재실행해도 같은 대체 경품을 재사용하고, 배정된 쿠폰·만료 쿠폰에는 영향을 주지 않는다. 재실행 시 경품이 중복 생성되지 않게 replaces_giveaway_id를 키로 식별하는 방식을 권장한다.


10.1 런북을 운영자가 한 번에 실행할 수 있게 관리용 명령(Spring Shell 또는 관리 API, 호스트 화면에는 노출하지 않음)으로 만든다: `pause-room`, `stop-persister`, `restore-seq`, `restore-stream-id`, `reopen-random-giveaway`(`CLOSED → OPEN`, `cutoff_*` 지움, 추첨 전에만), `create-replacement-giveaway`(남은 자리, `replaces_giveaway_id`, `lineage_id`, 유효 미배정 쿠폰 이관), `resume`. 각 단계는 결과(이전 값, 새 값)를 로그로 남긴다.

- **구현 (EVT-41, OPS-02):** `redis-recovery` 단독 프로필의 실행기로 만들었다(`--command`, 절차는 [ops-02 설계](../design/ops-02-redis-recovery.md)). 명령은 위 목록에 `inspect`(현재 값과 유실 구간 기록)와 `start-persister`(7단계)를 더했다. `pause-room`은 `room:{r}:paused`로 채팅 Lua 접수를 막고, `stop-persister`는 Persister 임대를 복구 도구 값(만료 없음)으로 덮어써 맡고 있던 Persister가 다음 연장에서 멈추게 하며, `start-persister`는 그 값만 지운다. `restore-seq`는 `max(Redis 순번, max(Stream 마지막 순번, DB 마지막 순번) + 여유값)`으로 올려 다시 실행해도 더 올라가지 않는다. `restore-seq`·`restore-stream-id`는 접수 정지 상태에서만, `resume`은 Persister를 다시 시작한 뒤에만, `create-replacement-giveaway`는 접수 정지 상태에서 Persister 커서가 Stream 끝에 닿은 뒤에만 실행하고, 커밋 직전에 접수 정지를 다시 확인해 그사이 재개되었으면 롤백한다(확인 직후 접수된 채팅이 판정 전에 원래 경품이 닫히지 않게). 대체 경품 정원이 0이면 원래 경품만 닫는다. 진행 중인 행사의 경품만 복구한다.

---

## 17. 설정값 [가정, 부하테스트로 조정]

| 이름 | 값 | 쓰는 곳 |
| --- | --- | --- |
| `chat.maxLength` | 500자 | 채팅 길이 (유니코드 코드포인트 기준. DB `VARCHAR(500)`과 같은 단위) |
| `qkok.chat.accept.rate-max` / `qkok.chat.accept.rate-window` | 5건 / 5초 | 16.1 |
| `qkok.chat.accept.dedup-ttl` | 600초 (최소 60초) | 16.1 |
| `chat.clientRetryWindow` | 60초 | 9.0 |
| 전체 채팅 배치 전파 설정 | 전송 주기·최대 크기, 커서 저장·복구, 큐·역압 관련 설정 [미정] | 16.10 |
| Chat Server 진행 위치의 Stream 정리 반영 | 진행 위치 확인 기준과 지연·장애 시 정리 정책 [미정] | 16.11 |
| `lease.ttl`, `lease.renewInterval` | 3초, 1초 | Persister |
| `qkok.persister.batch-size`, `poll-interval` | 1,000건, 200ms (원문 `persister.blockMs`. BLOCK 대신 빈 읽기 뒤 대기) | 16.2 |
| `qkok.persister.lease-ttl`, `lease-renew-interval`, `idle-timeout`, `scan-interval` | 3초, 1초, 10초, 1초 | 16.2 |
| `qkok.persister.retry-initial-delay`, `retry-max-delay`, `retry-alert-after` | 100ms, 5초, 30초 | 16.2 |
| `persister.txTimeout` → 대기 → Spring 종료 단계 → Docker 유예 | 5초 < 20초 < 25초 < 30초 (`qkok.persister.transaction-timeout`, `shutdown-wait`) | 종료 순서 |
| `qkok.stream-cleanup.interval`, `chat-retention`, `ended-key-ttl`, `alert-after` | 10초, 60초, 7일, 10분 (CHAT-10) | 16.11 |
| `random.drawWaitMax` | 30초 | 16.4 |
| 판별·임베딩·재판정 외부 호출 최대 묶음 | 각 5건 | 16.8 |
| `classifier.llmMaxAttempts`, `classifier.embedMaxAttempts` | 3회, 5회 | 16.8 |
| `classifier.workLease` | 30초 | 16.8 |
| 분류기 Stream 읽기 | 신규·재시도 각각 200건, 실행당 최대 8회 순회 | 16.8 |
| 분류기 PEL 재확인·인계 및 지연 경고 | 담당 워커 250ms, 다른 워커 인계 30초, 지연 경고 20회 초과 | 16.8 |
| `classifier.τ`, `τ_rep`, `δ` | 기본 0.80·0.70, 공통 표현 0.60·0.55, 지정 대상 0.45·0.45, 격차 0.03 | 16.8 |
| `classifier.llmTimeout`, `classifier.embedTimeout` | 20초, 10초 | 16.8 |
| `push.sendTimeout`, `push.lease` | 10초, 30초 | 16.9 |
| `room.endedFlagTtl` | 7일 | 16.11 |
| `push.maxAttempts` | 3회 | 16.9 |
| `qkok.board.cache-ttl` | 1초 (실측 결과 9.10) | 9.10 |
| `qkok.coupon-storage.presign-ttl`, `spring.servlet.multipart.max-file-size`·`max-request-size`, 요청당 쿠폰 수 | 60초, 5MB·101MB, 20장 | 8.2 |
| `qkok.giveaway.draw.interval`, `qkok.giveaway.draw.alert-after` | 1초, 30초 | 16.4 |
| `qkok.coupon-retention.interval` | 1시간 (미배정 경품 50개·쿠폰 200장·객체 삭제 500개씩) | 18장 |
| 쿠폰 이미지 삭제 재시도, 업로드 유예 | 1분부터 두 배씩 최대 1일, 업로드 키는 1시간 뒤부터 정리 | 6.5 V5 |
| `ws.heartbeat` | 10초/10초 | 8.3 |
| `client.reconnect` | 0.5초 × 2ⁿ, 최대 30초, ±50% | 9.0 |

---

## 18. 데이터 보관·삭제 [확정 정책]

| 데이터 | 보관 | 삭제 방법 |
| --- | --- | --- |
| Redis 방 키 (Stream, 순번) | 행사 종료 후 저장·분류·전파의 정리 조건을 만족할 때까지 | 16.11 |
| 채팅 본문 (`chat_messages`) | 행사 종료 후 90일 | [추후 구현 OPS-15] 배치로 행 삭제. 랜덤 추첨 근거는 `giveaway_entries`에 남음 |
| 질문 (`questions`) 중 `REJECTED` | 행사 종료 후 7일 (평가 데이터로 옮긴 뒤) | [추후 구현 OPS-15] 배치 삭제 |
| 질문·그룹 나머지 | 채팅과 함께 90일 | [추후 구현 OPS-15] 채팅 삭제 전에 삭제 (FK) |
| 당첨·현황판 (`giveaways`, `giveaway_winners`) | 기간 제한 없음 (요구사항 8.10) | — |
| 배정되지 않은 쿠폰 이미지 | 행사 종료 후 7일 | S3 객체 삭제 + `VOID` 처리 |
| 배정된 쿠폰 이미지 | 만료일 + 30일 (만료일이 없으면 행사 종료 + 1년) | S3 객체 삭제 (행은 남김) |
| 알림 | 생성 후 90일 | [추후 구현 OPS-09] 배치 삭제 |
| 탈퇴한 사용자 (`users`) | 행은 유지(FK·현황판) | 탈퇴 즉시 닉네임·공급자 식별자 익명화, `deleted_at` 기록, 웹 푸시 구독 삭제 (8.2 회원 탈퇴 처리) |
| 웹 푸시 구독 | 404·410 응답 시 | 발송 이후 갱신되지 않은 구독 삭제. 로그아웃·해지 시 해당 기기 구독 삭제는 [추후 구현 NOTI-02·11] |
| 평가 데이터 | 마스킹 뒤 보관, 팀 내부만 | — |

- 위 보관 기간과 삭제·보존 조건은 [확정]이다. 구체적인 삭제 작업의 실행 주기·배치 크기·스케줄러·실패 재처리는 구현자가 판단한다. 원문의 SQL·실행 간격은 구현 참고안이며, 개인정보 처리방침의 기간 일치는 원문대로 확인한다. OPS-09·15 배치 적용 전에는 알림·채팅·질문이 기한에 맞춰 자동 삭제되지 않는다. Redis Stream 정리(CHAT-10)와 쿠폰 이미지 정리(OPS-08)는 유지한다.
- **쿠폰 이미지 정리 구현 (OPS-08):** `persister` Worker가 쿠폰 저장소가 켜진 환경에서 1시간마다(`COUPON_RETENTION_INTERVAL`) 실행한다. ① 미배정 쿠폰은 경품 행 → 쿠폰 행 순서로 잠가(`SKIP LOCKED`) `VOID`로 바꾸고, ② 배정 쿠폰은 쿠폰 행만 잠가 `image_key`를 비운다. 두 경우 모두 같은 트랜잭션에서 키를 삭제 예정(6.5 V5)에 넣는다. ③ 시도할 때가 된 삭제 예정 키를 하나씩 지우고, 실패한 키는 1분부터 두 배씩 최대 하루까지 늦춰 다시 시도한다. 세 단계와 경품별 처리는 실패를 따로 다뤄, 한 객체나 경품의 오류가 다른 정리를 막지 않는다. 한 번에 경품 50개·쿠폰 200장·객체 500개까지 처리하고 나머지는 다음 주기에 이어 간다. 행사 종료 뒤 추첨을 기다리는 랜덤 경품(`RANDOM`·`CLOSED`)의 미배정 쿠폰은 추첨 재고이므로 추첨이 끝날 때까지 정리하지 않는다.

**알림 삭제 [추후 구현 OPS-09]** (매일은 원문 참고안): `DELETE FROM notifications WHERE created_at < now() - interval '90 days'` (종류와 관계없이 생성 후 90일).

**행사 데이터 삭제 순서 [추후 구현 OPS-15]** (행사 종료 + 90일이 지났고, **그 행사의 답변 시작 알림이 하나도 남지 않았을 때**만. 남아 있으면 재확인하며 다음 날 재확인은 원문 참고안)
```sql
-- precondition: NOT EXISTS (SELECT 1 FROM notifications WHERE event_id = :r AND type = 'ANSWER_STARTED')
UPDATE question_groups SET representative_question_id = NULL WHERE chat_room_id = :r;
DELETE FROM questions WHERE chat_room_id = :r;
DELETE FROM question_groups WHERE chat_room_id = :r;
DELETE FROM chat_messages WHERE chat_room_id = :r;
```
- 알림은 행사 종료 시각과 별개로 **생성 시각 기준**으로 지운다. 보관 중인 답변 시작 알림이 있으면 행사 데이터 삭제를 늦춘다. 행사 종료로 완료된 묶음에는 뒤늦게 분류된 질문을 추가하지 않는다.
- 경품·당첨자·참여자·행사 행은 지우지 않는다 (현황판).

---

## 19. 운영

**로컬 통합 환경 (OPS-17)**

- [공통 개발 환경](../../infra/README.md)에서 PostgreSQL·pgvector, Redis, 비공개 MinIO를 실행한다. 역할별 비밀값은 저장소와 이미지 밖에서 주입한다.
- 로컬 통합 시험에서도 동일 출처 쿠키, CSRF, Origin, JWT 폐기 검사를 유지한다. 아래 서버 사양은 배포 시의 가정이다.

**배치 (첫 구성, [가정])**
| 서버 | 띄우는 것 | 사양 (가정) |
| --- | --- | --- |
| 앱 서버 × 3 | 채팅 컨테이너 (`-Xmx1g`, `mem_limit` 1.5GB) + API 컨테이너 (`-Xmx512m`, 800MB, 3대 중 2대에만) | 4GB급 (예: t4g.medium) |
| 워커 서버 × 1 | 워커 컨테이너 (`persister,classifier,push`, `-Xmx1g`) | 2~4GB급. 서버 분리 여부는 ADR-010대로 측정 후 |
| Redis × 1 | Redis 7.x, AOF everysec, `/data` EBS | 2GB (t4g.small) |
| PostgreSQL × 1 | PostgreSQL 16 + pgvector (RDS 여부 [미정]) | — |

**관측**
- 저장 지연 경보 로그(CHAT-11)와 분류 실패 지표(QA-16)는 유지한다. 아래 지표의 통합 관측과 자동 경보 검증은 [추후 구현 OPS-13]이다.
- Spring Actuator + Micrometer → Prometheus → Grafana [추천].
- 꼭 볼 지표와 알람:

| 지표 | 알람 기준 (가정) |
| --- | --- |
| WebSocket 연결 수 (노드별) | 노드당 연결 한계의 80% |
| 채팅 Lua 오류율, 지연 p99 | 오류율 1% / 50ms |
| Stream 처리 지연 (Stream 마지막 ID와 `room_cursor` 차이, 건수) | 5,000건 또는 10초 |
| Chat Server별 Stream 읽기·배치 송신 지연, 느린 세션과 Redis 읽기 부하 | [미정] 부하·복구 검증 후 설정 |
| Persister 묶음 처리 시간 p99(`qkok.persister.batch`), 멈춘 방 수(`qkok.persister.rooms.halted`) | 500ms / 1개 이상 |
| 선착순 접수 → 당첨 커밋 p99 | 2초 |
| 랜덤 추첨 대기 | 30초 초과 |
| 질문 대기열 크기·가장 오래 기다린 시간 (`CANDIDATE`, `PENDING_EMBED`) | 2분 |
| LLM·임베딩 오류율, 429 횟수 | 10% |
| Web Push 서비스 수락·실패율, 구독 만료, 발송 지연 | — |
| Redis 메모리 사용률, AOF 재작성 실패 | 70% / 1회 |
| PostgreSQL 연결 수, 잠금 대기 | — |

**로그**
- JSON 한 줄 로그. 요청 ID, 사용자 ID, 방 ID, 작업 ID를 넣는다.
- **채팅 본문, 질문 본문, 쿠폰 정보, 토큰은 로그에 남기지 않는다.**

**배포**
- GitHub Actions: 테스트 → Jib로 이미지 하나 빌드 → 레지스트리(ECR 또는 Docker Hub) → 서버에서 `docker compose pull && up -d`.
- 이미지 태그는 커밋 해시. `latest`만 쓰지 않는다(되돌리기 위해).
- DB 스키마는 Flyway로 앱 시작 때 적용하되, **API 컨테이너 한 곳에서만** 적용 (`spring.flyway.enabled`를 프로필별로).
- 운영자가 선착순 진행 여부를 확인하고 진행 중에는 채팅 컨테이너 배포를 보류한다. 자동 차단은 [추후 구현 OPS-06]. API·워커는 롤링으로 배포할 수 있다.

**환경 변수와 비밀값**
| 이름 | 내용 |
| --- | --- |
| `SPRING_PROFILES_ACTIVE` | `chat` / `api` / `persister,classifier,push` |
| `SPRING_MAIN_WEB_APPLICATION_TYPE` | 워커만 `none` |
| `DB_URL`, `DB_USERNAME`, `DB_PASSWORD` | PostgreSQL |
| `REDIS_HOST`, `REDIS_PORT`, `REDIS_PASSWORD` | Redis |
| `OAUTH_GOOGLE_*`, `OAUTH_KAKAO_*` | 소셜 로그인 |
| JWT 설정 | [공통 검증 설정](../design/auth-04-jwt-validation.md)을 사용한다. API·Chat은 같은 Redis에 연결하며 폐기 검사는 별도 설정 없이 적용한다. |
| `COUPON_STORAGE_ENABLED`, `S3_BUCKET`, `AWS_REGION` | 쿠폰 이미지 저장소. API(업로드·서명 URL·삭제)와 워커의 `persister`(보관 기한 정리)에 같은 값을 주입한다. 운영 권한은 IAM 역할(기본 자격 증명 체인), 액세스 키 없음. API는 `PutObject`·`GetObject`·`DeleteObject`, 워커는 `DeleteObject`가 필요하다. 서명 URL 만료는 `qkok.coupon-storage.presign-ttl`(기본 60초) |
| `COUPON_RETENTION_INTERVAL` | 워커의 쿠폰 이미지 보관 정리 주기(ISO-8601, 기본 `PT1H`) |
| `S3_ENDPOINT`, `S3_ACCESS_KEY`, `S3_SECRET_KEY`, `S3_CREATE_BUCKET` | 로컬·CI MinIO 전용. 운영에서는 설정하지 않는다 |
| `GMS_ENABLED`, `GMS_KEY` | `classifier`에서 GMS 호출 활성화(기본 `false`) 및 인증. 임베딩 프로필은 `chat_rooms.embedding_profile`에 저장 |
| `VAPID_PUBLIC_KEY`, `VAPID_PRIVATE_KEY`, `VAPID_SUBJECT` | 웹 푸시 |
- 비밀값은 AWS SSM Parameter Store 또는 Secrets Manager에 두고 시작 때 주입한다. 저장소와 이미지에 넣지 않는다.

**로컬 개발**
- `docker compose`로 PostgreSQL(`pgvector/pgvector:pg16`), Redis 7, MinIO(S3 대용)를 띄운다.
- 외부 AI는 `local` 프로필에서 가짜 구현(고정 규칙, 무작위 벡터)으로 바꿔 끼울 수 있게 `EmbeddingModel`·`ChatModel` 인터페이스 뒤에 둔다.

---

## 20. 테스트 전략

| 종류 | 도구 | 대상 |
| --- | --- | --- |
| 단위 | JUnit 5, Mockito | 규칙 판별, 마스킹, 편입 조건(τ, τ_rep, δ)·완료 군집 제외, 현황판 마스킹, 상태 전이 |
| 통합 | Testcontainers (pgvector, Redis 7, MinIO) | API/JWT, Lua 스크립트, 다중 Chat Server의 XREAD 배치 전파, Persister 묶음, 추첨, 쿠폰 입력 코드·배정, 분류기 단계, Web Push 계약 |
| 동시성 | Testcontainers + 여러 스레드·여러 프로세스 | 아래 표 |
| 부하 | k6 또는 JMeter [미정] | 13장 측정 항목. 단계별 동시 접속, 선착순 버스트, 발표 직후 읽기 몰림, Chat Server 수평 확장과 Redis 읽기 부하 |
| AI 평가 | [Java 21 평가 명령과 Node.js 채점 도구](../../scripts/question-evaluation/README.md) | [OPS-05 합성 채팅 240건 평가](../design/qa-110-embedding-evaluation.md)에서 조정·검증 주제를 분리해 판별 재현율·편입 정밀도·재현율과 임계값을 비교한다. 기본값은 모의 실행이며 GMS 실측은 명시 실행으로 분리한다. 모델 호출별 지연과 채팅 접수부터 묶음 반영까지의 지연을 구분한다. |

**반드시 있어야 할 동시성·장애 테스트**
| # | 시나리오 | 기대 결과 |
| --- | --- | --- |
| 1 | 같은 방에 Persister 두 개를 동시에 돌림 | 채팅 중복 저장 없음, 당첨 중복 없음 (한쪽은 커서 UPDATE 0행) |
| 2 | 선착순 설정 정원 100명, 5,000명이 3초 안에 응모 | 유효 쿠폰이 100개 이상이면 정확히 100명. 더 적으면 시작 시 확정 상한과 실제 재고 이하. 당첨별 배정 한 장, 순번이 정확하고 계정 중복 없음 |
| 3 | 같은 `clientMsgId`로 재전송 (600초 안 / 밖) | 채팅 한 건, 판정 한 번 |
| 4 | Persister가 커밋 직후·방 상태 전달 전에 죽음 | 당첨·알림은 DB에 남고, 별도 푸시 발송기가 커밋된 알림을 처리. 재접속 시 내역으로 확인 |
| 5 | 랜덤 마감 직후 Persister가 멈춤 | 추첨이 기다렸다가 저장 완료 뒤 진행, 30초 넘으면 알람 |
| 6 | 답변 시작과 같은 그룹에 새 질문 편입 경합 | 묶음·질문자 알림 중복 없음. 시작 트랜잭션 시점에 포함된 질문자는 Push 대상. 늦게 편입되면 MVP 내 질문 화면에 ANSWERING 표시, 추가 Push는 [추후 구현 QA-04] |
| 6a | 다음 묶음 시작, 수동 완료 및 행사 종료 경합 | 행사당 진행 답변 최대 한 건. 종료된 행사에는 진행 답변이 없고 중복 완료 시 최초 시각 보존. 새 알림 기록 실패 시 이전 답변 유지 |
| 7 | 원문 진행자 병합·분리와 워커 편입 동시 | 제외(12/7 군집 수동 병합·분리 제외) |
| 8 | 원문 채팅 삭제와 1단계 질문 INSERT 동시 | 제외(12/7 채팅 삭제 제외) |
| 9 | 분류 작업 임대 만료 뒤 이전 작업자가 늦게 반영 | 세대·토큰 불일치로 반영 거절 |
| 10 | 호스트 쿠폰 무효 처리와 당첨자 수령 확인 경합 | [추후 구현 GIFT-12] 둘 중 하나만 성공. MVP는 수령 확인 멱등 및 정상 배정 상태 검증 |
| 11 | [추후 구현 OPS-01·02] Redis를 강제 종료 후 AOF로 재시작 (10.1 런북) | 순번 충돌 없음, 커서 아래로 새 ID가 생기지 않음 |
| 12 | 채팅 노드 1대 종료 | 다른 노드는 계속 전파한다. 다시 구독하면 최근 50건과 실시간 배치·본인 접수 응답을 순번별로 합친다. |
| 13 | 푸시 발송기 두 개가 같은 대기 행을 동시 선점, 임대 만료 뒤 이전 발송기가 늦게 완료 | 정상 임대 중 중복 선점 없음. 이전 claim의 완료가 새 상태를 덮어쓰지 않음. 발송 직후 장애 재시도의 중복 표시는 동일 알림 ID로 합쳐짐 |
| 14 | 대체 경품(같은 계열)에서 기존 당첨자가 다시 응모 | 당첨되지 않음 |
| 15 | 행사 종료 직후 늦게 도착한 채팅 (노드 메모리는 아직 `LIVE`) | Redis `ended` 표시로 거절, 순번·Stream이 다시 생기지 않음 |
| 16 | 원문의 호스트 편입 질문 문구 수정 및 재임베딩 | 제외. 군집 수동 관리 제외 합의 적용. 자동 편입과 MVP 답변 시점 알림은 #6·A6에서 검증 |
| 17 | 원문 대표 질문을 다른 그룹으로 이동 | 제외(12/7 질문 이동 제외). 최초 질문 대표는 추가 검증 참조 |
| 18 | 원문 다른 방 그룹으로 병합·이동 요청 | 제외. 기존 방 경계는 MVP 답변 시작·실패 후보 조회와 추후 수동 판정에 각각 적용(404, 변경 없음) |
| 19 | `/end` 처리 중 Redis 표시 뒤 DB 갱신 실패 → `/end` 재호출 | 채팅은 이미 막혀 있고, 재호출로 종료가 끝남. 정리 워커는 DB가 `ENDED`가 되고 16.11의 모든 소비자 정리 조건을 충족한 뒤에만 Stream을 지움 |
| 19a | 빈 행사와 전체 trim 후 종료, 종료 중 채팅 접수, 동시 종료 | 미생성 Stream은 `0-0`, trim된 Stream은 마지막 발급 ID를 보존한다. 차단 뒤 순번과 Stream은 증가하지 않으며 재요청은 최초 시각과 경계를 유지한다. |
| 19b | 경품 마감·신규 판정과 행사 종료 경합 | 먼저 확정된 결과를 보존하고 이미 취소된 경품의 새 당첨 처리를 차단한다. 다른 행사에는 영향이 없다. |
| 20 | 랜덤 마감 직후 행사 종료, Persister 지연 | 종료 뒤에도 추첨 스캐너가 저장 완료를 기다려 추첨을 마침 |
| 21 | 쿠폰 대량 등록·삭제와 선착순 시작 또는 판정 경합 | 시작 전 경품 행을 함께 잠근다. OPEN 이후 변경 요청은 거절한다. Persister는 2초 잠금 대기 한도 안에서 진행하거나 전체 롤백 후 재시도한다. 순위순 대기 배정은 추후 구현에서 검증 |
| 22 | 접수된 채팅의 응답이 유실된 뒤 행사 종료, 같은 `clientMsgId`로 재전송 | `EVENT_NOT_LIVE`가 아니라 원래 `CHAT_ACCEPTED` |

**변경 사항으로 추가된 검증** (원문 시나리오 번호 유지)
| # | 시나리오 | 기대 결과 |
| --- | --- | --- |
| A1 | 두 방·복수 Chat Server 구독자, 평시·버스트·묶음 경계 | 각 서버가 독립 XREAD로 방의 정상 접수 전체를 읽는다. 각 구독자는 자기 승인 이후 접수와 같은 seq 집합을 중복 없이 받는다. 최근 이력은 전파량과 별도로 집계한다. 타 방 메시지 노출 없음 |
| A2 | OAuth2 로그인 후 JWT REST·WebSocket 검증, 만료·변조·타 방 접근, 로그아웃·재시도 | 변조·만료·타 방 접근을 막는다. 로그아웃 시 여러 Chat 노드의 동일 JWT 연결을 닫고 재사용을 거절한다. 다른 로그인은 유지한다. 종료 미확인은 503, 재시도 완료는 204다. |
| A3 | 답변 시작·당첨·실제 지급, Push 구독 거부·만료 | 세 종류만 발송. 답변 완료 Push와 개인 WS 알림/ACK 없음. CHAT_ACCEPTED는 동작한다. 구독 거부·미수신에도 본인 알림 내역을 확인하고 404/410 구독을 정리한다. 읽음은 추후 |
| A4 | 이미지·코드 누락, 동일 코드 동시 등록 | 누락 거절, 중복 0건, 실패 시 등록·S3 객체 일관성. 자동 인식 없이 등록 가능. 목록 썸네일은 추후 |
| A5 | 선착순 시작 전·후 채팅, 동일 마이크로초, 중복 시작, 이미 당첨된 계정, 행사 종료 경합 | 시작 전 제외, 중복 시작에서 경계·상한 유지, 호스트 제외·중복 방어. 종료 전 확정 결과 보존. 개별 취소·개인 미당첨 전달은 추후 |
| A6 | 완료 그룹과 동일·유사 질문, 답변 중 그룹에 새 편입 | 완료 그룹만 맞으면 신규, 최초 대표 유지, 완료 그룹 또는 알림은 변경하지 않음. 답변 중 편입은 화면에 표시. 늦은 편입 Push는 추후 |
| A7 | LLM 연속 실패, 호스트 조회 및 추후 수동 판정 | UNVERIFIED 호스트 표시, 자동 편입·알림 없음. [추후 구현 QA-20] 판정 시 상태 전이·타 방 차단·이전 Worker 결과 무효 |
| A8 | 랜덤 후보 0명·정원 미만·쿠폰 부족·중복 유저·cutoff 이후 채팅 | min(설정 정원, 고유 후보, 가용 쿠폰)명만 선정. 전원 선정은 재고 충분할 때만, 후보·재고 0이면 0명 종료. 후보 스냅샷과 중복 제약 확인 |
| A9 | 같은 방의 Persister 저장을 지연 또는 중단한 상태에서 Stream에 채팅 접수 | DB 커밋 전에 각 Chat Server가 배치를 전송. Persister는 기존 DB 커서부터 재개하고 AI는 기존 Consumer Group·저장 확인 절차 유지 |
| A10 | Persister와 AI는 전진했지만 Chat Server 한 대가 뒤처진 상태에서 행사 중 trim 또는 행사 종료 정리 시도 | 확정될 소비자 위치 정책으로 필요한 Stream 레코드에 대한 안전성을 검증. DB 커서·AI PEL·Chat Server 처리 위치를 따로 대조하고, 종료 경계의 최종 배치 정리 조건 확인 |
| A11 | 느린 Chat Server·클라이언트를 섞고, 같은 채팅 유입에서 Chat Server를 늘림 | 설계 확정 후 역압·재동기화 검증. 정상 노드 영향, 배치·수신 지연, Redis 읽기 요청·전송량, Persister·AI 지연을 기록 |
| A12 | Chat Server 재시작과 사용자 재입장 | 남은 서버의 독립 전파 지속. 재입장 시 새 승인 경계 이후 수신을 검증한다. 장애 전 읽기 위치 복구는 [추후 구현 CHAT-13]. REST 백필·구독 복원은 추후 구현에서 시나리오를 재적용 |
| A13 | 개인 Web Push와 실시간 화면 상태 경로 대조 | Web Push 3종·채팅 수신이 화면 상태 중계와 독립. 화면 상태에 Pub/Sub를 채택할 경우 채팅 배치가 채널을 사용하지 않는지 확인 |
| A14 | 군집 및 편입된 질문의 수동 관리 경로, 실패 후보 조회 | 수동 수정·제외·복원 경로 없음, 호스트 실패 후보 조회 유지. 편입 전 후보의 수동 판정은 추후 |
| A15 | 보관 기한 경과 전후와 FK·S3·알림 참조를 대조 | 18장 보관 기간·대상별 정리가 지켜짐. 답변 시작 알림이 참조하는 질문 묶음는 남기고 당첨·현황판과 랜덤 후보 근거를 유지. 구체 실행 스케줄은 구현자가 결정 |
| A16 | 두 노드에서 방 구독 경계 측정, 구독 승인 전에 접수된 채팅이 승인 이후 배치로 도착 | 경계 이하 채팅은 최근 이력으로만 표시하고 늦은 배치와 중복되지 않는다. 재입장 이후 새 경계를 적용. Push 내 알림 목록과 방 상태 조회는 독립적으로 동작 |
| A17 | 선착순 시작 재고 0, 재고가 정원보다 적음, START·등록·삭제 동시 요청 | 재고 0은 시작 거절·표시. 상한은 min(설정 정원, 시작 재고)로 고정. 진행 중에는 추가·삭제 거절. 배정 실패 롤백과 실제 재고 없는 당첨 0건 |
| A18 | 랜덤 추첨과 쿠폰 등록·삭제 경합, 배정 실패 또는 Worker 재시작 | 경품 락 아래 결과 최대 min(정원, 고유 후보, 가용 재고), 당첨자별 쿠폰 한 장. 실패 시 당첨·배정·알림·후보 스냅샷 일부 커밋 없음 |
| A19 | 진행 중 선착순과 마감된 랜덤이 있는 행사를 종료 | 신규 채팅·응모·판정 차단, 미시작·열린 경품 종료, 기존 당첨·배정·알림 보존, 마감 랜덤은 워터마크 이후 추첨 |
| A20 | Redis 장애 대체 경품 생성과 미배정 쿠폰 이관 재실행 | 원래 당첨·배정은 보존하고, 유효한 미배정 쿠폰만 단 한 번 논리적으로 옮긴다. 기존 코드·S3 키 유지, 지급/만료 쿠폰 이관 금지, 이관 실패 시 부분 반영 없음, 같은 계열 기존 당첨 제외 |

- **C 파트 OPS-16 검증 (#147):** A5·A8·A17·A18·A19를 API·채팅 접수 Lua·실제 Persister·추첨 Worker로 잇는 종단 통합 테스트와 지급 정합성 불변 조건(당첨자마다 쿠폰 1장, 쿠폰이 배정된 당첨에만 발송 대기 알림), 기능별 테스트 대응은 [OPS-16 C 파트 통합 검증](../design/ops-16-c-verification.md)에 정리했다.


---

## 21. 코드 구조 [추천]

하나의 Gradle 프로젝트, 하나의 이미지. 패키지는 기능 단위로 나누고, 실행 역할은 `@Profile`로 켠다.

```text
com.<team>.event
├── common          설정, 오류 응답, 보안, Redis·DB 공통, 방 잠금 헬퍼(pg_advisory_xact_lock)
├── auth            OAuth2 로그인, JWT, 사용자
├── room            행사, 호스트·참여자, 입장, 행사 상태 캐시
├── chat
│   ├── ws          STOMP 설정, 인터셉터(Principal, 구독 권한), 채팅 수신 핸들러     @Profile("chat")
│   ├── lua         채팅 Lua, 임대 Lua
│   └── relay       방 Stream 독립 XREAD, 배치 생성 → 로컬 STOMP 구독자 전송              @Profile("chat")
├── persist         Persister 루프, 커서 펜싱, Stream 정리                           @Profile("persister")
├── giveaway        경품, 선착순 판정, 랜덤 마감·추첨, 쿠폰 등록·배정·무효·이미지 보관 정리, 현황판
├── question
│   ├── api         호스트·참여자 질문 API                                             @Profile("api")
│   ├── classifier  1단계 규칙, 2단계 LLM, 3단계 임베딩·편입                          @Profile("classifier")
│   └── answer      답변 상태 전이
├── notify          알림 저장·조회, Web Push 발송기(읽음은 추후)                               @Profile("push") (발송기)
└── ops             Redis 장애 복구 명령 (16.12)
```
- `giveaway`의 판정·배정 코드는 Persister(워커), 랜덤 추첨 Worker 및 추후 구현 API(수동 추첨·재배정)가 **같은 코드**를 쓴다.
- `question`의 방 잠금·알림 생성 코드는 API(호스트 작업)와 분류기(워커)가 **같은 코드**를 쓴다. 분류 워커를 Java로 정한 이유다.

---

## 22. 구현 범위 및 기능 ID

기능명세서의 항목 ID를 구현 범위 식별자로 사용한다. 3장의 8.1~8.11은 기존 기획서 항목 번호다. 포함 요구사항은 상위 흐름의 조건으로 검증하며 각 ID마다 전용 화면이나 엔드포인트를 추가할 필요는 없다. 상세 기능의 시작 조건·완료 기준은 같은 폴더 [기능명세서](기능명세서.md)에 있다.

최근 채팅 복원과 화면 병합을 포함해 MVP 79개, 추후 구현 36개다. CHAT-05는 인증·만료 처리를 유지하고 8.3의 후속 보완만 미룬다. 부분 구현된 ID는 남은 완료 기준으로 분류한다. 이미 구현한 구독 정리(404·410), 복구 실행기와 쿠폰 이관 검증(A20) 등은 유지한다.

| 영역 | MVP ID | 추후 구현 ID | 설계 위치 |
| --- | --- | --- | --- |
| 인증·사용자 | AUTH-01·AUTH-02·AUTH-03·AUTH-04·AUTH-05·AUTH-06·AUTH-07 | AUTH-08·AUTH-09·AUTH-10 | 3장, 8.1~8.2, 11장 |
| 행사·입장 | ROOM-01·ROOM-02·ROOM-03·ROOM-04·ROOM-05·ROOM-06 | ROOM-07·ROOM-08·ROOM-09 | 3장, 8.2, 9.0, 15장, 16.11 |
| 실시간 채팅 | CHAT-01·CHAT-02·CHAT-05·CHAT-06·CHAT-07·CHAT-08·CHAT-09·CHAT-10·CHAT-11·CHAT-04·CHAT-12·CHAT-14 | CHAT-03·CHAT-13 | 7장, 8.2~8.3, 9.0~9.3, 16.1~16.2, 16.10~16.11 |
| 질문·답변 | QA-01·QA-02·QA-03·QA-05·QA-07·QA-08·QA-09·QA-10·QA-11·QA-12·QA-13·QA-14·QA-15·QA-16·QA-17·QA-18 | QA-04·QA-06·QA-19·QA-20 | 3.4, 8.2, 9.7~9.8, 16.6~16.8 |
| 경품·추첨 | PRIZE-01·PRIZE-02·PRIZE-03·PRIZE-07·PRIZE-08·PRIZE-09·PRIZE-10·PRIZE-04·PRIZE-05·PRIZE-11 | PRIZE-06·PRIZE-12·PRIZE-13 | 3.1, 6장, 8.2, 9.4~9.5, 10.1, 16.3~16.4 |
| 기프티콘 | GIFT-01·GIFT-02·GIFT-03·GIFT-04·GIFT-08·GIFT-09·GIFT-10 | GIFT-05·GIFT-06·GIFT-07·GIFT-11·GIFT-12·GIFT-13·GIFT-14·GIFT-15·GIFT-16 | 3.2, 6장, 8.2, 9.6, 11장, 16.5, 18장 |
| 알림 | NOTI-01·NOTI-03·NOTI-04·NOTI-06·NOTI-07·NOTI-08·NOTI-09·NOTI-10 | NOTI-02·NOTI-05·NOTI-11·NOTI-12 | 3.4, 8.2, 9.8~9.9, 16.9, 18장 |
| 현황판 | RES-01·RES-02 | RES-03·RES-04 | 3.3, 8.2, 9.10, 11장, 15장 |
| 운영·검증 | OPS-03·OPS-04·OPS-05·OPS-07·OPS-08·OPS-10·OPS-11·OPS-12·OPS-14·OPS-16·OPS-17 | OPS-01·OPS-02·OPS-06·OPS-09·OPS-13·OPS-15 | 4장, 10~13장, 15~20장 |

**추후 구현 공통 원칙**

- API 표의 후속 행과 테스트의 후속 기대 결과는 설계 보존용이다. DB 호환 컬럼이나 상태값을 보존해도 MVP에서 그 상태를 생성할 의무는 없다.
- Google·코드 입장이 기본이다. Kakao·닉네임 수정·행사 수정·QR·공유 링크·JWT 재발급은 해당 ID의 후속 범위에 둔다.
- MVP 검증은 입장·재연결 시 최근 채팅 복원과 전체 채팅 전파, 질문·답변, 선착순과 랜덤, 실제 쿠폰 지급·수령, Web Push 3종 및 본인 알림 내역, 참여자 현황판을 포함한다.
- 답변 중 새 편입 알림, 원문 펼치기, 수동 판정은 자동 질문 처리와 호스트의 실패 상태 확인을 대신하지 않는다.
- 지급 대기·재고 보충 자동 배정·재배정, 쿠폰 수정·VOID·수동 지급·대체·신고·썸네일은 조건과 테스트를 보존한다. MVP의 호스트 배정 전 삭제·정합성·쿠폰 이미지 보관은 유지한다.

---

## 변경이력

**2026-12-10 · 6장 스키마 갱신 (COMMON-31).** 버전은 팀장 확정 전이다.

- 6장을 Flyway V2(팀 ERD 기준 + 제약 보강) 기준으로 갱신. 미적용 설계는 6.5로 이동
- `effective_capacity` 미사용(남은 자리는 계산), `PAUSED`·`COMMITTED` 상태 폐기, 사전 당첨 슬롯 미사용 재확인
- `users.provider`는 `google`만 허용 (Kakao 로그인 미진행)
- `coupons.image_key` NULL 허용(보관 기한 뒤 이미지 삭제), 쿠폰·당첨 경품 일치 복합 FK 추가

**2026-12-07 · v1.3 기반.** 원문 ADR 날짜 및 확정·추천·가정·미정 상태를 유지하며, 아래는 이번 요청에서 확인한 사항이다.

| 합의 | 반영 사항 | 상세 위치 |
| --- | --- | --- |
| 01 | 선착순을 Persister DB 트랜잭션에서 판정 | 6.2, 9.3~9.4, 16.2~16.3 |
| 02 | PostgreSQL DISTINCT user_id와 cutoff로 랜덤 후보 조회 | 6장, 7.6, 9.5, 13장, 16.4 |
| 03 | JWT 인증 | 5.4, 7.2, 8.1~8.3, 11·14·19장 |
| 04 | Java Spring AI와 외부 판별·임베딩 API | 5.4, 9.7, 14장, 16.8 |
| 05 | 전체 채팅 전파 | 4.2, 7.2~7.3, 8.3, 9.0·9.2, 16.10, 17·20장 |
| 06 | 호스트 군집 수동 병합·분리·이동·수정 제외 | 3.4, 6장, 8.2, 9.7~9.8, 14~16·20장 |
| 07 | 답변 시작·당첨·기프티콘 지급 알림 3종 | 3.4, 6장, 8.3, 9.8~9.9, 16.3·16.5~16.6·16.9 |
| 08 | 개인 알림은 Web Push만 | 7.3, 8장, 9.0·9.9, 16.9, 20장 |
| 09 | PostgreSQL SoT, 미저장 채팅 일부 유실 허용 | 4.4, 7.1·7.5, 10·16·19장 |
| 10 | 총 2만·방당 1만·동시 2행사 및 채팅 규모 | 4.1~4.2, 요약 규모 절 |
| 11 | 자동 지급 우선·수동 지급 선택 | 3.2, 8.2, 9.6, 16.5 |
| 12 | Nginx 선택 | 5.1~5.2, 8.1·8.3, 10.2 |
| 13 | 행사 참여자만 기간 제한 없이 현황판 | 3.3, 8.2, 11·15·18장 |
| 14 | 동일 Spring Boot Docker 이미지와 역할별 컨테이너 | 5.1~5.4, 7.6, 19장 |
| 15 | XREAD, room_cursor, 행사당 Persister 1개 및 AI Consumer Group | 7장, 9.3, 16.1~16.2·16.8·16.11~16.12 |
| 16 | 호스트 버튼으로 즉시 선착순 시작 | 3.1, 6.3~6.4, 8.2, 16.3, 17·20장 |
| 17 | 선착순 조건·취소·재당첨 규칙 | 3.1, 9.4, 10.1, 15장, 16.3 |
| 18 | 기프티콘 이미지 + 코드 직접 입력·중복 검증 | 3.1~3.2, 6장, 8.2, 16.5 |
| 19 | 원문 데이터 보관 정책 적용 | 18장 |
| 20 | 완료 군집 재유입은 새 군집, 사후 알림 제외 | 3.4, 6장, 8.2~8.3, 9.8, 16.8, 18·20장 |
| 21 | 호스트와 참여자만 | 2~3장, 6장, 8장, 9·15·16장 |
| 22 | 채팅 삭제 제외, Redis 도배 방지 | 3장, 6장, 7.4, 8장, 16.1·16.7~16.8, 20장 |
| 23 | 랜덤 세부 정책 원문 승인 | 6장, 9.5, 16.4 |
| 24 | 최초 질문을 대표로 사용 | 3.4, 6장, 14장, 16.6·16.8 |
| 25 | 캐싱·조회 최적화는 구현자 판단 | 8.2, 9.10, 13~14·17장 |
| 26 | 성능 수치 초기 목표, 부하 테스트로 조정 | 4.3, 13·17·19·20장 |

적용 경계 및 원문 대조는 [검증표](검증표.md)를 참조한다.

**2026-12-07 · 추가 회의, 실시간 채팅 전파.** 전체 채팅을 누락 없이 전달하기 위해 각 Chat Server의 독립 Redis Streams `XREAD`와 WebSocket 배치 전송을 확정했다. Persister와 AI의 기존 읽기 경로는 유지한다. 채팅 전파에서 Redis Pub/Sub를 제외하며 화면 상태용 Pub/Sub 적용은 별도로 검토한다. 배치·커서·정리·역압·Redis 읽기 부하의 후속 설계와 테스트 근거를 12장·16.10~16.11·20장 및 검증표에 추가했다.

**2026-12-07 · 재검토.** 군집 수동 제외·복원 제외, 판별 실패 대응 분리, 데이터 보관·삭제 정책 확정과 배치 방식 구분, JWT 인증과 재발급·세부 구현 구분을 반영했다. 요약 그림 1·2·3·5·6을 최신 설계로 교체했다. 재검증 근거와 변경 범위는 검증표를 참조한다.

**2026-12-07 · 수동 군집 관리 범위 정정.** 편입된 질문의 수동 편집·제외·복원 및 수정 후 재임베딩을 구현 범위에서 제외했다. 답변 중 신규 질문의 자동 편입과 답변 시작 알림, 편입 전 실패 후보 조회·판정의 별도 범위를 유지한다. 변경 근거는 검증표 참조.

**2026-12-08 · 구현 기준 정리.** 기능명세서 115개를 MVP 87개와 추후 구현 28개로 연결했다. 승인 이후 채팅 전파, 재고 제약 하의 추첨·배정 동시 커밋, 선착순 재고 0 시작 거절·진행 중 재고 변경 차단, 장애 대체 경품 미배정 쿠폰 이관 및 행사 종료 동작을 반영했다. API·DDL·Redis·복구 런북·테스트의 적용 경계는 검증표를 본다.
