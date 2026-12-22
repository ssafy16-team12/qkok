<p align="center">
  <img src="docs/images/readme/cover.png" width="100%" alt="큐콕 QKok — 방송은 보던 곳에서, 참여는 큐콕에서">
</p>

<h1 align="center">큐콕 · QKok</h1>

<p align="center">
  <strong>채팅은 자유롭게, 같은 질문은 한곳에.</strong><br>
  AI가 비슷한 질문을 모으고, 진행자가 답변을 시작하면 질문한 사람에게 알려드립니다.
</p>

<p align="center">
  <a href="#-주요-기능">🎬 시연</a> ·
  <a href="#-서비스-아키텍처">🏗️ 아키텍처</a> ·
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

### 💬 실시간 채팅

참여 코드로 행사에 입장하면 호스트와 참여자가 같은 채팅방에서 대화할 수 있습니다.

<p align="center">
  <img src="docs/images/readme/chat.gif" width="620" alt="왼쪽 호스트가 보낸 환영 인사와 오른쪽 참여자들의 채팅이 두 화면에 함께 표시됩니다.">
</p>

> **[채팅 순서 유지](backend/src/main/java/com/team12/platform/chat/ws/ChatBroadcaster.java)** · 채팅 서버는 방마다 접수 순번을 매겨 Redis Streams에 기록합니다. 같은 방의 참여자에게는 여러 메시지를 순서대로 묶어 WebSocket으로 보냅니다.

### 🧩 AI 질문 묶기

AI가 소스 코드 공개를 물은 **4명의 질문을 하나로 묶고**, 개발 언어에 관한 질문은 따로 보여 줍니다.

<p align="center">
  <img src="docs/images/readme/grouping.gif" width="620" alt="오른쪽 채팅에서 소스 코드 공개 질문이 이어지자 왼쪽 대표 질문의 질문자 수가 1명에서 4명으로 늘어납니다.">
</p>

> **[질문 비교](docs/design/qa-127-semantic-review.md)** · 채팅에서 질문을 골라 임베딩으로 문장의 의미가 얼마나 비슷한지 계산합니다. 판단이 애매한 후보는 GPT-4o mini가 한 번의 답변으로 해결할 수 있는지 다시 확인합니다.

### 🔔 답변 알림

호스트가 **답변 시작**을 누르면 참여자는 알림을 받고 **내 질문**에서 답변 상태를 확인합니다.

<p align="center">
  <img src="docs/images/readme/answers.gif" width="620" alt="호스트가 답변을 시작하고 완료하면 참여자의 내 질문에서도 같은 상태가 표시됩니다.">
</p>

> **[질문자별 알림](docs/design/qa-99-answers.md)** · 답변을 시작하면 서버가 해당 묶음에 질문을 남긴 계정마다 알림을 한 건씩 저장합니다. 발송 워커가 각 계정의 구독 기기에 Web Push를 보냅니다.

### 🎁 선착순 경품

경품이 열리면 채팅 한 번으로 응모합니다. 서버에 접수된 순서로 당첨자를 정하고 **내 당첨**에 쿠폰을 지급합니다.

<p align="center">
  <img src="docs/images/readme/first-come.gif" width="620" alt="아이스 아메리카노 선착순 이벤트에서 참여자가 저요!를 보내고 당첨 안내를 받습니다.">
</p>

> **[당첨과 쿠폰 지급](backend/src/main/java/com/team12/platform/giveaway/selection/FirstComeJudge.java)** · 경품 시작 이후의 채팅을 접수 순번대로 확인해 계정당 한 번만 집계합니다. 당첨 기록과 쿠폰 배정을 한 트랜잭션에 저장해 둘 중 하나만 처리되는 일을 막습니다.

### 🎲 랜덤 추첨

응모 기간에 채팅을 여러 번 보내도 추첨 기회는 한 번입니다. 결과는 **경품 현황**에서 바로 확인할 수 있습니다.

<p align="center">
  <img src="docs/images/readme/draw.gif" width="620" alt="호스트가 응모를 마감하고 추첨하면 참여자의 경품 현황에 당첨자가 표시됩니다.">
</p>

> **[응모자 확정과 추첨](backend/src/main/java/com/team12/platform/giveaway/selection/RandomDrawService.java)** · 마감 순번까지 채팅이 모두 저장되면 호스트와 중복 계정을 제외해 응모자 명단을 확정합니다. 서버는 `SecureRandom`으로 명단을 섞어 당첨자를 뽑습니다.

<details>
<summary>📱 화면별 이미지와 시연 정보</summary>

| 행사 운영과 채팅 | 질문 목록과 내 질문 | 경품 운영과 내 당첨 |
| :---: | :---: | :---: |
| [![행사 운영과 채팅](docs/images/readme/live.png)](docs/images/readme/live.png) | [![질문 목록과 내 질문](docs/images/readme/questions.png)](docs/images/readme/questions.png) | [![경품 운영과 내 당첨](docs/images/readme/prizes.png)](docs/images/readme/prizes.png) |

GIF는 실제 시연 영상에서 장면을 발췌해 재생 속도와 호스트 화면 색상을 조정했습니다. 표지와 정지 화면은 실제 Vue 화면에 예시 데이터를 넣었습니다.

[시연 환경 구성](https://github.com/ssafy16-team12/qkok-traffic-generator/blob/main/tools/local/README.md) · [촬영 안내](https://github.com/ssafy16-team12/qkok-traffic-generator/blob/main/docs/filming.md)

</details>

## 🌐 서비스 아키텍처

[![QKok 시스템 아키텍처 — Vercel에서 웹앱을 받은 브라우저가 AWS EC2의 Nginx에 연결하고, API·채팅 서버와 워커가 Redis, PostgreSQL, S3 및 외부 서비스를 이용합니다.](docs/images/readme/aws.png)](docs/images/readme/aws.png)

<p align="center">
  <a href="docs/images/readme/aws.png">🔎 원본 확대</a> ·
  <a href="docs/images/readme/architecture.png">🔀 데이터 흐름</a> ·
  <a href="docs/design/auth-01-google-login.md">🔐 로그인</a> ·
  <a href="docs/design/qa-127-semantic-review.md">🧠 AI 워커</a>
</p>

## 🧰 기술 스택

<p align="center">
  <strong>프론트엔드</strong><br>
  <img src="docs/images/readme/stack/web.svg" width="640" alt="Vue 3, Vite, JavaScript, WebSocket STOMP, Web Push">
</p>

<p align="center">
  <strong>백엔드</strong><br>
  <img src="docs/images/readme/stack/server.svg" width="640" alt="Java 21, Spring Boot 4, Spring Security, JWT, Gradle">
</p>

<p align="center">
  <strong>데이터 · AI</strong><br>
  <img src="docs/images/readme/stack/data.svg" width="640" alt="PostgreSQL 16, Redis 7, Flyway, pgvector, SSAFY GMS">
</p>

<p align="center">
  <strong>인프라</strong><br>
  <img src="docs/images/readme/stack/infra.svg" width="640" alt="Vercel, Nginx, Docker, Amazon EC2, Amazon S3">
</p>

## 📊 성능과 트러블슈팅

| 로컬 시험 | 결과 | 측정 근거 |
| --- | --- | --- |
| 💬 한 행사 1만 명 구독 · 60초간 채팅 100건 | 누적 수신 **100만 건** · 격리 시험 전원 수신 p95 **401.3ms** | [격리 시험·리허설·촬영 비교](docs/verification/ops-03/README.md) |
| ⚡ 1만 명 중 5,000명이 3초 안에 전송 | DB **5,000건** 저장 · **2,877건** 전원 수신 확인 후 관측 중단 | [STOMP 연결이 끊긴 이유](docs/troubleshooting/chat-stomp-timeout.md) |
| 🧠 실제 GMS 질문 묶기 · Redis 접수부터 DB 반영까지 | 평시 p95 **2.815초** · 대규모 5회 합산 p95 **8.357초** | [시험 조건과 편입 정확도](docs/troubleshooting/question-clustering.md#qa-127-운영-코드-검증) |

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

| <a href="https://github.com/chooh1010"><img src="https://avatars.githubusercontent.com/u/118969326?v=4&amp;s=200" width="96" alt="chooh1010"></a> | <a href="https://github.com/ChoiSeungeon"><img src="https://avatars.githubusercontent.com/u/149062712?v=4&amp;s=200" width="96" alt="ChoiSeungeon"></a> | <a href="https://github.com/chominju02"><img src="https://avatars.githubusercontent.com/u/120126604?v=4&amp;s=200" width="96" alt="chominju02"></a> |
| :---: | :---: | :---: |
| <sub>[chooh1010](https://github.com/chooh1010)</sub> | <sub>[ChoiSeungeon](https://github.com/ChoiSeungeon)</sub> | <sub>[chominju02](https://github.com/chominju02)</sub> |
| 실시간 채팅<br>Web Push<br>참여자 화면 | 인증 · 행사<br>질문 분류<br>답변 관리 | 채팅 저장<br>추첨 · 쿠폰<br>호스트 화면 |
