# 호스트 화면(모바일)

화면 시안 C안의 호스트 모바일 화면 7개(C15~C21)를 `/host` 아래에 구현한다(#158). 공통 뼈대(#155)의 API 호출, 로그인 상태, 채팅 연결, 테마를 그대로 쓴다.

## 화면과 경로

| 시안 | 경로 | 서버 API |
| --- | --- | --- |
| C15 행사 개설 | `/host/new` (`host-create`) | `POST /api/events` |
| C16·C17 대시보드 | `/host/events/{id}` (`host-event`) | `GET /api/events/{id}`, `POST .../start`, `POST .../end`, 경품·질문 요약 |
| C18 질문 목록 | `/host/events/{id}/questions` | `GET .../question-groups?status=OPEN,ANSWERING,ANSWERED`, `questions/unverified`, `questions/ungrouped`, `answer-start`, `answer-end` |
| C19 경품 운영 | `/host/events/{id}/giveaways` | `GET .../giveaways`, `POST /api/giveaways/{id}/start`, `.../close` |
| C20 경품 만들기 | `/host/events/{id}/giveaways/new` | `POST /api/events/{id}/giveaways` |
| C21 쿠폰 등록 | `/host/events/{id}/giveaways/{giveawayId}/coupons` | `POST·GET /api/giveaways/{id}/coupons`, `DELETE /api/coupons/{id}` |

경로는 `src/host/routes.js`에 따로 두어 참여자 화면 담당과 라우터 파일 충돌을 줄인다. 모두 로그인이 필요하고, 호스트 권한은 `GET /api/events/{id}`의 `myRole`로 확인한다.

## 결정

| 축 | 결정 | 이유 |
| --- | --- | --- |
| 갱신 | 방 이벤트(`/topic/events/{id}`)를 받으면 곧바로 다시 조회하고, 화면이 보이는 동안 5초마다 조회한다 | 경품 이벤트는 Pub/Sub라 놓칠 수 있고(SPEC 7.3), 선착순 당첨 수와 질문 묶음 변화에는 이벤트가 없다 |
| 화면 계산 | 서버 응답 → 표시 문구·버튼 상태를 `src/host/model.js` 순수 함수로 분리 | 컴포넌트 테스트 도구 없이 단위 테스트한다 |
| 참여 코드 | 개설 응답의 코드를 `localStorage`에 행사별로 최근 20개 보관 | 코드는 `POST /api/events` 응답에만 있다 |
| 쿠폰 유효기간 | 날짜만 고르고, 그 날짜의 지역 시간 23:59:59를 ISO로 보낸다 | API는 시각(`Instant`)을 받는다 |
| 위험 동작 | 행사 종료와 랜덤 마감은 확인 창을 거친다 | 되돌릴 수 없다 |
| 쿠폰 등록·삭제 | 진행 중 선착순은 둘 다 막고, 끝난 경품(마감 선착순, 추첨 완료, 취소)은 등록만 막고 미배정 쿠폰 삭제는 허용한다 | 서버(`CouponService`)는 진행 중 선착순만 막는다. 끝난 경품에 새 쿠폰은 배정될 일이 없다 |
| 묶이지 않은 채팅 | 4단계 개수를 누르면 그 단계 질문 원문을 읽기 전용으로 펼친다 | QA-07·08은 판별 실패 후보와 미분류를 구분해 보여 줘야 한다 |

## 시안과 다른 점

- 경품은 `LIVE` 행사에서만 만들 수 있다(SPEC 8.2). 시안 C16의 "경품 준비됨, 쿠폰 등록됨" 대신 시작 뒤에 준비한다는 안내를 둔다.
- 쿠폰 재고 응답에 이미지가 없어(GIFT-16 추후) 목록의 썸네일은 빈 칸이다.
- 참여 코드를 보관하지 않은 기기(다른 기기, 저장소 삭제)에서는 코드 대신 안내 문구를 보여 준다.

## 다른 담당과 맞출 것

- 행사(B 파트): 호스트에게 `GET /api/events/{id}`로 참여 코드를 돌려줄지.
- 참여자 화면: 홈(C2)의 "행사 열기"를 `host-create`로 연결. 대시보드의 "채팅방 들어가기"는 이름이 `room`이고 `eventId` 파라미터를 받는 경로가 생기면 나타난다.

## 검증

- 단위 테스트 24개: 경품 카드 상태별 표시·동작(쿠폰 없음, 행사 미진행, 진행 중 진행률, 랜덤 마감), 경품 정렬, 대시보드 요약, 질문 묶음 집계·정렬, 미분류 4단계 원문 보존, 쿠폰 등록·삭제 가능 상태, 쿠폰 행(만료·배정·삭제 가능), 가장 빠른 만료, 지역 날짜, API 경로·CSRF·multipart, 참여 코드 보관(최근 20개, 저장소 오류), 호스트 경로의 로그인 이동과 ID 검사.
- `npm run lint`, `format:check`, `test`(41개), `build` 통과.
- 로컬 서버에서 추첨 완료 뒤 행사를 종료한 경품의 미배정 쿠폰 삭제가 허용되는 것을 확인했다.
