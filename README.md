<!-- 표지와 GIF를 교체할 때 해당 파일이 포함된 커밋으로 아래 원본 주소도 갱신합니다. -->
<p align="center">
  <img src="https://raw.githubusercontent.com/ssafy16-team12/qkok/e1a9f296d75b49ca20d7bc4d23f1015b96ee161a/docs/images/readme/cover.png" width="100%" alt="큐콕 QKok — 방송은 보던 곳에서, 참여는 큐콕에서">
</p>

<h1 align="center">큐콕 · QKok</h1>

<p align="center">
  <strong>채팅은 자유롭게, 같은 질문은 한곳에.</strong><br>
  AI가 비슷한 질문을 모으고, 진행자가 답변을 시작하면 질문한 사람에게 알려드립니다.
</p>

<p align="center">
  <a href="#-주요-기능">🎬 시연</a> ·
  <a href="#-서비스-아키텍처">🌐 아키텍처</a> ·
  <a href="#-기술-스택">🧰 기술 스택</a> ·
  <a href="#-성능과-트러블슈팅">📊 성능</a> ·
  <a href="#-팀-소개">👥 팀</a>
</p>

<p align="center">
  <a href="docs/requirements/SPEC_요약.md">📖 서비스 소개</a> ·
  <a href="infra/README.md">🚀 로컬 실행</a> ·
  <a href="https://github.com/ssafy16-team12/qkok-traffic-generator">🧪 부하 시험</a>
</p>

## 🎬 주요 기능

<details>
<summary>🖼️ 이미지가 보이지 않으면 개별 파일 열기</summary>

[표지](docs/images/readme/cover.png) · [행사 입장](docs/images/readme/entry.gif) · [실시간 채팅](docs/images/readme/chat.gif) · [질문 묶기](docs/images/readme/grouping.gif) · [AI 답변 초안](docs/images/readme/draft.gif) · [답변 알림](docs/images/readme/answers.gif) · [선착순 경품](docs/images/readme/first-come.gif) · [랜덤 추첨](docs/images/readme/draw.gif) · [행사 이력](docs/images/readme/history.gif)

</details>

### 🎟️ 행사 개설과 입장

호스트가 행사를 열고 코드를 공유하면 참여자는 Google 로그인 후 코드로 입장합니다.

<p align="center">
  <img src="https://raw.githubusercontent.com/ssafy16-team12/qkok/e1a9f296d75b49ca20d7bc4d23f1015b96ee161a/docs/images/readme/entry.gif" width="620" alt="호스트가 Qkok Talk를 시작하고 참여자가 코드를 입력해 행사에 입장합니다.">
</p>

> **[행사별 역할](docs/design/room-01-event-creation.md)** · 행사를 만들 때 개설자의 입장 기록도 저장합니다. 같은 계정으로 다른 행사에 들어가면 그 행사에서는 참여자로 활동할 수 있습니다.

### 💬 실시간 채팅

**내 질문 · 경품 · 알림**을 확인하고 돌아와도 대화와 읽던 위치가 유지됩니다.

<p align="center">
  <img src="https://raw.githubusercontent.com/ssafy16-team12/qkok/e1a9f296d75b49ca20d7bc4d23f1015b96ee161a/docs/images/readme/chat.gif" width="620" alt="행사에 참여한 사람들의 인사와 질문이 두 화면에 같은 순서로 도착합니다.">
</p>

> **[실시간 전파](backend/src/main/java/com/team12/platform/chat/ws/ChatBroadcaster.java) · [화면 전환](frontend/src/pages/RoomPage.vue)** · 서버는 Redis에 접수한 채팅을 순번대로 묶어 WebSocket으로 보냅니다. 참여자가 같은 행사 안에서 탭을 옮겨도 웹앱은 채팅 구독을 유지합니다.

### 🧩 질문 판별과 유사 질문 묶기

소스 코드 공개를 물은 **4명**의 질문이 한곳에 모입니다. 개발 언어를 묻는 질문은 따로 남습니다.

<p align="center">
  <img src="https://raw.githubusercontent.com/ssafy16-team12/qkok/e1a9f296d75b49ca20d7bc4d23f1015b96ee161a/docs/images/readme/grouping.gif" width="620" alt="오른쪽의 여러 질문이 왼쪽에서 소스 코드 공개와 개발 언어 두 묶음으로 정리됩니다.">
</p>

> **[판별 기준](docs/troubleshooting/question-intent.md) · [의미 비교](docs/design/qa-127-semantic-review.md)** · 물음표만으로 질문을 확정하지 않습니다. 호스트에게 묻는 내용이 있는지 먼저 살핀 뒤 임베딩으로 후보를 찾고, 애매한 조합은 AI가 같은 답변으로 해결할 수 있는지 다시 확인합니다.

### ✍️ 호스트용 AI 답변 초안

호스트는 말투나 강조할 내용을 입력하고, AI가 작성한 초안을 검토한 뒤 직접 답변합니다.

<p align="center">
  <img src="https://raw.githubusercontent.com/ssafy16-team12/qkok/e1a9f296d75b49ca20d7bc4d23f1015b96ee161a/docs/images/readme/draft.gif" width="620" alt="호스트가 개발 언어에 관한 답변 초안을 만드는 동안 참여자의 내 질문은 답변 대기 상태입니다.">
</p>

> **[초안 생성](backend/src/main/java/com/team12/platform/question/draft/AnswerDraftService.java)** · 행사 제목, 대표 질문, 요청 내용에서 개인정보를 가린 뒤 GMS에 보냅니다. 초안은 호스트만 보며 생성만으로 답변 상태가 바뀌지 않습니다.

### 🔔 답변 알림과 내 질문

**답변 시작**을 누르면 해당 질문을 한 참여자에게 알림이 갑니다. **내 질문**에서 답변 중과 완료 상태를 확인합니다.

<p align="center">
  <img src="https://raw.githubusercontent.com/ssafy16-team12/qkok/e1a9f296d75b49ca20d7bc4d23f1015b96ee161a/docs/images/readme/answers.gif" width="620" alt="참여자가 앱 내 알림을 열고 내 질문에서 답변 상태를 확인합니다.">
</p>

> **[질문자별 알림](docs/design/qa-99-answers.md)** · 같은 묶음에 여러 번 질문해도 계정마다 알림 한 건을 저장합니다. 푸시를 구독한 기기에는 발송 워커가 Web Push를 보냅니다.

### 🎁 선착순 경품과 당첨함

경품이 열리면 채팅 한 번으로 응모합니다. 당첨 화면에서 쿠폰을 받고 **당첨함**에서 다시 열 수 있습니다.

<p align="center">
  <img src="https://raw.githubusercontent.com/ssafy16-team12/qkok/e1a9f296d75b49ca20d7bc4d23f1015b96ee161a/docs/images/readme/first-come.gif" width="620" alt="참여자가 아이스 아메리카노 경품에 응모하고 당첨 화면에서 쿠폰 열기 버튼을 확인합니다.">
</p>

> **[당첨과 쿠폰 지급](backend/src/main/java/com/team12/platform/giveaway/selection/FirstComeJudge.java)** · 접수 순번대로 계정당 한 번만 응모를 인정합니다. 당첨과 쿠폰 배정을 함께 저장하고, 참여자가 수령하면 경품 현황에 반영합니다.

### 🎲 랜덤 추첨

호스트가 응모를 마감하고 추첨하면 참여자는 **경품 현황**에서 결과를 확인합니다.

<p align="center">
  <img src="https://raw.githubusercontent.com/ssafy16-team12/qkok/e1a9f296d75b49ca20d7bc4d23f1015b96ee161a/docs/images/readme/draw.gif" width="620" alt="호스트가 치킨 교환권 응모를 마감하고 추첨한 뒤 참여자 화면에 당첨 결과가 표시됩니다.">
</p>

> **[응모자 확정과 추첨](backend/src/main/java/com/team12/platform/giveaway/selection/RandomDrawService.java)** · 마감 순번까지 채팅이 저장되면 호스트와 중복 계정을 제외합니다. 서버는 `SecureRandom`으로 명단을 섞어 당첨자를 뽑습니다.

### 🗓️ 참여한 행사와 재입장

진행 중인 행사에는 코드 없이 돌아갑니다. 종료된 행사도 **참여한 행사**에서 경품 결과를 다시 볼 수 있습니다.

<p align="center">
  <img src="https://raw.githubusercontent.com/ssafy16-team12/qkok/e1a9f296d75b49ca20d7bc4d23f1015b96ee161a/docs/images/readme/history.gif" width="620" alt="참여한 행사 목록에서 지난 경품 현황을 확인한 후 진행 중인 Qkok Talk에 돌아갑니다.">
</p>

> **[행사 목록과 이동](frontend/src/participant/myEvents.js)** · 서버가 로그인한 사용자의 입장 기록을 최근 순으로 최대 50건 돌려줍니다. 웹앱은 행사별 역할에 따라 운영 화면이나 참여자 화면을 엽니다.

<details>
<summary>📱 주요 화면과 영상 구간 보기</summary>

| 실시간 채팅 | 답변 중인 질문 | 경품 당첨 |
| :---: | :---: | :---: |
| [![실시간 채팅](docs/images/readme/live.png)](docs/images/readme/live.png) | [![질문 목록과 내 질문](docs/images/readme/questions.png)](docs/images/readme/questions.png) | [![경품 운영과 당첨 화면](docs/images/readme/prizes.png)](docs/images/readme/prizes.png) |

GIF는 6분 46초 분량의 녹화본에서 두 화면을 함께 발췌하고 재생 속도를 조정했습니다.

| 구간 | 주요 장면 |
| --- | --- |
| 00:00–00:35 | 로그인 · 개설 · 참여 코드 · 입장 |
| 00:35–01:08 | 실시간 채팅 · 질문 판별 · 유사 질문 묶기 |
| 01:08–01:31 | 답변 시작 · 앱 내 알림 · 완료 |
| 01:31–02:13 | 가상 참여자 1만 명 입장과 구독 · 평시 채팅 |
| 02:13–02:57 | 선착순 응모 · 2,500명 집중 전송과 수신 확인 · 당첨 연출 |
| 02:57–03:29 | 쿠폰 수령 · 당첨함 재열람 · 지급 상태 갱신 |
| 03:29–04:24 | 랜덤 경품 생성 · 이미지와 코드 등록 · 마감 · 추첨 · 배정 |
| 04:24–05:14 | 행사 종료 · 경품 결과와 내 당첨 조회 |
| 05:14–05:46 | 행사 이력 · 종료된 행사 경품 조회 · 진행 중인 행사 재입장 |
| 05:46–06:46 | 내 질문 · AI 초안 요청과 검토 · 답변 시작과 완료 |

[시연 환경 구성](https://github.com/ssafy16-team12/qkok-traffic-generator/blob/main/tools/local/README.md) · [촬영 안내](https://github.com/ssafy16-team12/qkok-traffic-generator/blob/main/docs/filming.md)

</details>

## 🌐 서비스 아키텍처

[![QKok 시스템 아키텍처 — Vercel에서 웹앱을 받은 브라우저가 AWS EC2의 Nginx에 연결하고, API·채팅 서버와 워커가 Redis, PostgreSQL, S3 및 외부 서비스를 이용합니다.](docs/images/readme/aws.png)](docs/images/readme/aws.png)

<p align="center">
  <a href="docs/design/auth-01-google-login.md">🔐 로그인</a> ·
  <a href="docs/design/qa-127-semantic-review.md">🧠 AI 워커</a>
</p>

호스트용 AI 답변 초안은 API 서버가 GMS에 요청합니다. 초안 기록은 MyBatis로 별도 MySQL에 저장합니다.

## 🧰 기술 스택

<p align="center">
  <strong>프론트엔드</strong><br>
  <img src="docs/images/readme/stack/web.svg" width="640" alt="Vue 3, Pinia, Vite, JavaScript, WebSocket STOMP, Web Push">
</p>

<p align="center">
  <strong>백엔드</strong><br>
  <img src="docs/images/readme/stack/server.svg" width="640" alt="Java 21, Spring Boot 4, Spring Security, JWT, Gradle">
</p>

<p align="center">
  <strong>데이터 · AI</strong><br>
  <img src="docs/images/readme/stack/data.svg" width="640" alt="PostgreSQL 16, MySQL 8.4, Redis 7, Flyway, pgvector, SSAFY GMS">
</p>

<p align="center">
  <strong>인프라</strong><br>
  <img src="docs/images/readme/stack/infra.svg" width="640" alt="Vercel, Nginx, Docker, Amazon EC2, Amazon S3">
</p>

웹 화면은 Vue Router로 이동하고 Pinia로 로그인과 행사 정보를 공유합니다. 로컬에서는 Docker Compose와 MinIO를 사용하며 GitHub Actions로 변경 사항을 검증합니다.

## 📊 성능과 트러블슈팅

아래 수치는 별도 시험 기록입니다. 영상에서 2,500명이 집중 전송한 장면과 시험 조건이 다릅니다.

| 로컬 시험 | 결과 | 측정 근거 |
| --- | --- | --- |
| 💬 한 행사 1만 명 구독 · 60초간 채팅 100건 | 누적 수신 **100만 건** · 격리 시험 전원 수신 p95 **401.3ms** | [격리 시험·리허설·촬영 비교](docs/verification/ops-03/README.md) |
| ⚡ 1만 명 중 5,000명이 3초 안에 전송 | DB **5,000건** 저장 · **2,877건** 전원 수신 확인 후 관측 중단 | [STOMP 연결이 끊긴 이유](docs/troubleshooting/chat-stomp-timeout.md) |
| 🧠 실제 GMS 질문 묶기 · Redis 접수부터 DB 반영까지 | 평시 p95 **2.815초** · 대규모 5회 합산 p95 **8.357초** | [시험 조건과 편입 정확도](docs/troubleshooting/question-clustering.md#qa-127-운영-코드-검증) |

- 🔎 [응모나 잡담이 질문 목록에 올라오는 문제를 어떻게 줄였을까?](docs/troubleshooting/question-intent.md)
- 🧩 [유사도가 0.9256인데 왜 ‘2부’ 질문이 나뉘었을까?](docs/troubleshooting/question-session-particles.md)
- 🚦 [한 행사에 질문이 몰려도 다른 행사를 처리하려면?](docs/troubleshooting/question-classifier-performance.md)
- 🔎 [표현이 다른 질문을 언제 AI로 다시 비교할까?](docs/adr/0007-semantic-placement.md)
- 🏁 [선착순 마지막 한 자리에 요청이 몰리면?](docs/design/ops-16-c-verification.md)
- 🎙️ [진행자가 답변 완료를 잊으면?](docs/adr/0004-answer-auto-completion.md)

## 📚 프로젝트 문서

| 주제 | 바로가기 |
| --- | --- |
| 📝 기획 | [기능명세서](docs/requirements/기능명세서.md) · [상세 SPEC](docs/requirements/SPEC.md) · [검증표](docs/requirements/검증표.md) |
| 🏗️ 설계 | [기능별 설계](docs/design/) · [기술 결정 기록](docs/adr/) · [트러블슈팅](docs/troubleshooting/) |
| 🚀 실행 | [로컬 개발 환경](infra/README.md) · [부하 시험 방법](https://github.com/ssafy16-team12/qkok-traffic-generator#로컬-큐콕에-실제-단계별-부하-보내기) · [28회 측정 기록](docs/verification/ops-03/data/runs.csv) |
| 🤝 협업 | [개발 보드](https://github.com/orgs/ssafy16-team12/projects/1) · [기여 안내](CONTRIBUTING.md) · [AI 협업 지침](AGENTS.md) |

## 👥 팀 소개

**SSAFY 16기 12팀 · 콕콕콕**

| <a href="https://github.com/ChoiSeungeon"><img src="https://avatars.githubusercontent.com/u/149062712?v=4&amp;s=200" width="96" alt="ChoiSeungeon"></a> | <a href="https://github.com/chooh1010"><img src="https://avatars.githubusercontent.com/u/118969326?v=4&amp;s=200" width="96" alt="chooh1010"></a> | <a href="https://github.com/chominju02"><img src="https://avatars.githubusercontent.com/u/120126604?v=4&amp;s=200" width="96" alt="chominju02"></a> |
| :---: | :---: | :---: |
| **최승언 · 팀장**<br><sub>[ChoiSeungeon](https://github.com/ChoiSeungeon)</sub> | 조용현<br><sub>[chooh1010](https://github.com/chooh1010)</sub> | 조민주<br><sub>[chominju02](https://github.com/chominju02)</sub> |
| 인증 · 행사<br>질문 분류<br>답변 관리 | 실시간 채팅<br>Web Push<br>참여자 화면 | 채팅 저장<br>추첨 · 쿠폰<br>호스트 화면 |
