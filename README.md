<p align="center">
  <img src="docs/images/readme/cover.png" width="100%" alt="QKok 큐콕 — 방송은 보던 곳에서, 참여는 큐콕에서">
</p>

<h1 align="center">큐콕 · QKok</h1>

<p align="center">
  <strong>빠르게 흘러가는 채팅 속에서, 여러 사람이 궁금해하는 질문을 찾아냅니다.</strong><br>
  실시간 채팅부터 AI 질문 묶기, 답변 알림, 경품 추첨까지 한곳에서 진행하는 행사 참여 서비스입니다.
</p>

<p align="center">
  <a href="#주요-기능">기능</a> ·
  <a href="#서비스-아키텍처">아키텍처</a> ·
  <a href="#성능-검증">성능</a> ·
  <a href="#기술적-고민">기술 선택</a> ·
  <a href="#로컬-실행">실행</a> ·
  <a href="#팀-소개">팀</a>
</p>

## 큐콕을 만든 이유

> “발표 자료는 어디서 받을 수 있나요?”<br>
> “슬라이드 다운로드 링크가 궁금해요!”

두 질문에 필요한 답은 하나입니다. 채팅이 빠르게 올라오면 진행자는 같은 질문이 몇 번 나왔는지 파악하기 어렵고, 질문을 보낸 사람은 언제 답을 들을 수 있을지 몰라 계속 화면을 지켜봐야 합니다.

큐콕은 **한 번에 답할 수 있는 질문을 묶어** 진행자에게 대표 질문과 질문자 수를 보여줍니다. 진행자가 답변을 시작하면 해당 질문을 보낸 참여자에게 알립니다. 방송은 평소 이용하던 플랫폼에서 시청하고, 참여 코드를 입력해 큐콕에 입장하면 됩니다.

## 주요 기능

아래는 실제 시연 영상을 기능별로 발췌해 재생 속도를 조정한 장면입니다. 왼쪽은 **호스트**, 오른쪽은 **참여자** 화면입니다.

### 01. 같은 행사에서 실시간으로 대화하기

호스트가 행사를 만들고 참여 코드를 공유합니다. 참여자는 Google 계정으로 로그인해 입장하고, 행사가 시작되면 같은 방의 사람들과 채팅할 수 있습니다.

홈의 **참여한 행사**에서 직접 연 행사를 포함해 최근 입장한 행사 최대 50개를 볼 수 있습니다. 행사가 끝난 뒤에도 이 목록에서 경품 현황을 확인할 수 있습니다.

![호스트가 보낸 환영 인사가 참여자 화면에 나타나고 두 화면에 같은 채팅이 올라오는 모습](docs/images/readme/chat.gif)

### 02. 여러 사람의 질문을 하나로 모으기

참여자는 채팅창에 평소처럼 질문을 씁니다. 영상에서 처음 등록된 질문은 “큐콕 소스 코드도 나중에 공개하시나요?”입니다. 비슷한 질문이 들어오면 왼쪽 카드의 질문자 수가 **1명에서 4명**으로 늘어납니다. 개발 언어에 대한 질문은 별도 카드에 표시됩니다.

![소스 코드 공개 여부를 묻는 채팅은 한 묶음으로 모이고 개발 언어 질문은 새로 등록되는 모습](docs/images/readme/grouping.gif)

### 03. 내 질문의 답변 시점 확인하기

호스트가 **답변 시작**을 누르면 참여자는 알림을 받고 **내 질문**에서 진행 상태를 확인합니다. 호스트가 직접 답변을 완료하거나 다음 답변을 시작하면 이전 질문이 완료됩니다. 행사가 끝나면 진행 중인 마지막 답변도 완료됩니다.

![호스트가 답변을 시작하고 참여자가 알림과 내 질문에서 답변 중, 답변 완료를 확인하는 과정](docs/images/readme/answers.gif)

### 04. 채팅으로 경품에 응모하기

**선착순** 경품은 시작 이후 유효한 채팅이 서버에 접수된 순서로 당첨자를 정합니다. 아래 장면에서는 참여자가 “저요!”를 보내자 세 자리가 채워지고 당첨 알림이 뜹니다. 당첨자는 **내 당첨**에서 본인의 쿠폰을 열 수 있습니다.

![호스트가 선착순 경품을 시작한 뒤 참여자가 채팅을 보내고 당첨 안내를 받는 모습](docs/images/readme/first-come.gif)

<details>
<summary><strong>랜덤 추첨과 당첨 현황 보기</strong></summary>

랜덤 경품은 응모 기간에 채팅을 보낸 참여자 중에서 추첨합니다. 한 사람이 여러 번 채팅해도 한 번만 응모됩니다. 호스트가 응모를 마감하고 추첨하면 참여자는 경품 현황에서 결과를 확인합니다.

![치킨 교환권 추첨이 끝나고 참여자 현황판에 당첨자 한 명이 표시되는 모습](docs/images/readme/draw.gif)

</details>

<details>
<summary><strong>호스트와 참여자 화면 비교하기</strong></summary>

표지와 아래 화면은 큐콕의 실제 Vue 화면에 예시 데이터를 넣어 구성했습니다. 왼쪽은 호스트의 다크 모드, 오른쪽은 참여자의 라이트 모드입니다.

| 행사 운영과 채팅 | 질문 목록과 내 질문 | 경품 운영과 내 당첨 |
| :---: | :---: | :---: |
| [![행사 운영과 채팅](docs/images/readme/live.png)](docs/images/readme/live.png) | [![질문 목록과 내 질문](docs/images/readme/questions.png)](docs/images/readme/questions.png) | [![경품 운영과 내 당첨](docs/images/readme/prizes.png)](docs/images/readme/prizes.png) |

</details>

## 서비스 아키텍처

![Vue 화면과 API·Chat, Redis Streams에서 채팅을 읽는 저장 및 분류 워커, PostgreSQL과 외부 서비스 간의 주요 흐름](docs/images/readme/architecture.png)

[편집 가능한 SVG](docs/images/readme/architecture.svg) · [역할별 실행 설정](infra/README.md) · [상세 설계와 인터페이스](docs/requirements/SPEC.md)

하나의 Spring Boot 애플리케이션을 실행 프로필에 따라 다섯 역할로 나눕니다. 채팅 전파와 AI 처리를 분리해 모델의 응답을 기다리는 동안에도 대화가 이어집니다.

| 역할 | 처리하는 일 |
| --- | --- |
| API | 로그인과 행사 권한을 확인하고 질문, 답변, 경품, 쿠폰을 관리합니다. |
| Chat | WebSocket으로 채팅을 받아 Redis에서 행사별 순번을 부여하고 구독자에게 모아서 보냅니다. |
| 저장 | Persister가 채팅을 순서대로 PostgreSQL에 저장하고 경품 당첨과 쿠폰 배정을 처리합니다. |
| 분류 | Classifier가 같은 Redis 스트림을 독립적으로 읽습니다. 원문이 DB에 저장된 것을 확인하고 질문 후보를 등록한 뒤 비슷한 질문을 묶습니다. |
| Push | DB에 기록된 답변 시작과 당첨 알림을 읽어 구독한 기기에 Web Push로 보냅니다. |

### 기술 스택

| 영역 | 사용 기술 |
| --- | --- |
| 웹 | Vue 3 · Vue Router · Pinia · Vite · WebSocket · STOMP · Web Push |
| 서버와 인증 | Java 21 · Spring Boot 4 · Google OAuth 2.0 · JWT |
| 저장과 처리 | PostgreSQL 16 · pgvector · Redis 7 (Streams) · Flyway · MinIO |
| 질문 분석 | SSAFY GMS · GPT-4o mini · text-embedding-3-large |
| 개발과 검증 | Docker Compose · GitHub Actions · [큐콕 트래픽 제너레이터](https://github.com/ssafy16-team12/qkok-traffic-generator) |

## 성능 검증

채팅 전파와 질문 묶기는 각각 다른 조건에서 측정했습니다. p95는 측정값을 빠른 순서로 정렬했을 때 95% 지점의 시간입니다.

| 측정 대상 | 시험 조건 | 결과 |
| --- | --- | --- |
| [평시 채팅 전파](docs/verification/ops-03/README.md) | 한 행사에 가상 사용자 1만 명이 구독한 뒤 100명이 60초간 한 번씩 전송 | 각 회차 누적 수신 **100만 건** · 전원 수신 p95 격리 시험 **401.3ms**, 리허설 **478.6ms**, 촬영 **879.7ms** |
| [채팅 집중 전송](docs/troubleshooting/chat-stomp-timeout.md) | 한 행사 1만 명 중 5,000명이 3초 안에 한 번씩 전송 | DB에 **5,000건** 저장 · **2,877건**의 전원 수신을 확인한 시점에 연결 오류로 시험 중단 |
| [평상시 질문 묶기](docs/troubleshooting/question-clustering.md#qa-127-운영-코드-검증) | 두 행사 합계 채팅 300건 중 질문 60건 | p95 **2.815초** · 60건 중 59건이 5초 이내 |
| [채팅이 몰릴 때 질문 묶기](docs/troubleshooting/question-clustering.md#qa-127-운영-코드-검증) | 두 행사에 약 3초간 채팅 1만 건, 질문 100건 포함 · 5회 반복 | 합산 p95 **8.357초** · 500건 중 488건이 10초 이내 |

채팅은 가상 사용자가 보낸 시점부터 마지막 구독자가 받을 때까지 측정했습니다. 평시 세 회차는 빌드와 실행 조건이 달라 성능 변화로 해석할 수 없습니다. 집중 전송 중 확인하지 못한 메시지의 유실 여부와 두 행사 합산 2만 명의 동시 접속 성능은 추가 검증이 필요합니다. [28회 측정 기록과 기능별 검증 결과](docs/verification/ops-03/README.md)에서 확인할 수 있습니다.

질문 묶기는 실제 GMS를 사용해 Redis 접수부터 PostgreSQL에 각 질문의 묶음이 처음 기록될 때까지 측정했습니다. 화면 갱신 시간은 제외했습니다.

대규모 질문 시험에서 기존 묶음에 합친 161건 중 160건이 올바른 편입이었고(**정밀도 99.4%**), 합쳐야 할 165건 중 160건을 찾아냈습니다(**재현율 97.0%**). 같은 합성 표본을 반복한 결과이며, 5회 중 한 회의 p95는 10.635초였습니다. [실제 촬영](docs/verification/ops-03/README.md#질문이-제대로-묶였는가)에서는 같은 주제가 나뉘거나 다른 주제가 섞이는 사례도 확인했습니다.

## 기술적 고민

| 질문 | 선택과 근거 |
| --- | --- |
| [문장이 비슷하면 같은 질문일까?](docs/troubleshooting/question-clustering.md) | 주차 요금과 짐 보관 요금은 서로 다른 답이 필요합니다. 질문의 대상과 조건을 먼저 비교하고, 판단이 애매한 후보만 [AI로 다시 확인합니다](docs/adr/0007-semantic-placement.md). |
| [유사도 0.9256인데 왜 다른 묶음이 됐을까?](docs/troubleshooting/question-session-particles.md) | ‘2부는’의 조사가 시간 표현을 가렸습니다. 조사 뒤 문맥을 확인해 ‘2부 시작’과 묶되, 일정이 다를 수 있는 ‘다음 발표’는 구분했습니다. |
| [한 행사에 질문이 몰리면 다른 행사도 기다려야 할까?](docs/troubleshooting/question-classifier-performance.md) | 한 워커에서 최대 5건씩 묶어 4개 요청까지 병렬로 처리합니다. 여러 행사에 기회를 주고, 여유가 있으면 같은 행사의 다른 묶음에도 배정합니다. |
| [선착순 마지막 한 자리에 요청이 몰리면?](docs/design/ops-16-c-verification.md) | 서버 접수 순번으로 순서를 정하고 당첨, 쿠폰 배정, 알림 기록을 한 트랜잭션에서 처리합니다. |
| [호스트가 답변 완료를 잊으면?](docs/adr/0004-answer-auto-completion.md) | 한 행사에서 한 번에 한 질문만 답변 중으로 유지하고, 다음 답변 시작이나 행사 종료 시 이전 답변을 완료합니다. |

## 로컬 실행

JDK 21, Node.js 24, Docker Compose를 준비합니다. 저장소 루트에서 처음 한 번만 `.env.example`을 `.env`로 복사하고 `DB_PASSWORD`, `REDIS_PASSWORD`, `MINIO_ROOT_USER`, `MINIO_ROOT_PASSWORD`를 설정합니다.

```bash
docker compose up --build -d
docker compose ps
```

1. PostgreSQL, Redis, MinIO가 모두 `healthy`가 되면 [로컬 개발 안내](infra/README.md)에 따라 API를 먼저 실행해 마이그레이션을 적용합니다.
2. [Google 로그인과 JWT 설정](docs/design/auth-01-google-login.md)을 확인하고 Chat과 Worker를 실행합니다. 기본 `local` 프로필에서는 실제 GMS 스케줄러가 실행되지 않습니다.
3. 별도 터미널에서 `frontend`로 이동해 `npm ci`, `npm run dev`를 차례로 실행하고 표시된 주소를 엽니다.

[전체 시연 환경 구성](https://github.com/ssafy16-team12/qkok-traffic-generator/blob/main/tools/local/README.md) · [영상 촬영 안내](https://github.com/ssafy16-team12/qkok-traffic-generator/blob/main/docs/filming.md) · [부하 시험 방법](https://github.com/ssafy16-team12/qkok-traffic-generator#로컬-큐콕에-실제-단계별-부하-보내기)

## 팀 소개

**SSAFY 16기 12팀 · 콕콕콕**

| 팀원 | 주요 담당 |
| --- | --- |
| [chooh1010](https://github.com/chooh1010) | 실시간 채팅 · WebSocket 인증과 권한 · Web Push · 공통 및 참여자 화면 |
| [ChoiSeungeon](https://github.com/ChoiSeungeon) | 로그인과 인증 · 행사 관리 · AI 질문 판별과 군집화 · 답변 관리 |
| [chominju02](https://github.com/chominju02) | 채팅 저장 · 경품 추첨 · 쿠폰과 현황판 · 호스트 화면과 테마 |

## 프로젝트 문서

- [서비스 요약](docs/requirements/SPEC_요약.md) · [기능명세서](docs/requirements/기능명세서.md) · [상세 SPEC](docs/requirements/SPEC.md) · [검증표](docs/requirements/검증표.md)
- [설계 문서](docs/design/) · [기술 결정 기록](docs/adr/) · [트러블슈팅](docs/troubleshooting/)
- [기여 안내](CONTRIBUTING.md) · [AI 협업 지침](AGENTS.md) · [개발 보드](https://github.com/orgs/ssafy16-team12/projects/1)

<details>
<summary>저장소와 빌드 식별자</summary>

| 항목 | 식별자 |
| --- | --- |
| GitHub 저장소 | `ssafy16-team12/qkok` |
| Java 그룹 · 패키지 | `com.team12` · `com.team12.platform` |
| Gradle 프로젝트 | `platform` |
| 로컬 Docker 이미지 | `team12-platform:local` |
| GitHub Projects | `Team 12 - Development` |

</details>
