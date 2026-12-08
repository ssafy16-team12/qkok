# 기여 안내

## 이슈와 작업 식별자

- GitHub Issue에 관련 MVP 기능 ID, 구현 범위, 완료 조건과 담당자를 기록한다. 팀장이 합의한 업무 단위로 관련 기능 ID를 묶는다.
- 이슈 제목은 `[CHAT] 채팅 접수 구현` 형식으로 작성한다. 실제 이슈 번호가 #12인 경우 작업 ID는 `CHAT-12`다. 기능명세서의 ID는 Issue와 PR에 별도 항목으로 적는다.
- 도메인 접두사는 AUTH, ROOM, CHAT, QA, EVT, GIFT, NOTI, RESULT, FE, INFRA, COMMON, DOCS, TEST를 사용한다.
- 작업 상태는 Backlog → To Do → In Progress → In Review → Done을 사용한다. 우선순위는 P0, P1, P2를 사용한다. `develop`에 병합된 이슈를 Done으로 옮긴다.

| 항목 | 예시 |
| --- | --- |
| 브랜치 | `feat/CHAT-12-chat-ingestion` |
| 커밋 | `feat(chat): [CHAT-12] 채팅 접수 구현` |
| 일반 PR 제목 | `[CHAT-12] 채팅 접수 구현` |
| 이슈 종료 참조 | `Closes #12` |

## 브랜치와 병합

- `develop`은 기본 브랜치이자 개발·통합 브랜치다. 개발 환경에는 `develop`, 운영 환경에는 `main`을 배포한다.
- 일반 작업은 `develop`에서 분기하고 `develop`을 대상으로 PR을 연다. 일반 PR은 Squash Merge, `develop`에서 `main`으로 가는 배포 PR은 Merge Commit을 사용한다.
- 병합 전 작성자 외 팀원 한 명 이상이 승인하고, CI 통과와 리뷰 지적 해결을 확인한다. 일반 작업 브랜치는 병합 후 삭제한다. `develop`과 `main`의 직접 push, force push, 삭제는 금지한다. 긴급하게 `main`을 수정한 내용은 `develop`에도 반영한다.
- `main`과 `develop`에는 PR과 팀원 승인을 요구하는 브랜치 보호가 적용된다. GitHub Actions의 `Required CI`는 변경된 영역의 검사 결과를 모으며, 문서만 바뀐 PR에도 결과가 표시된다. 필수 상태 검사로 등록된 `Required CI`가 통과해야 병합할 수 있다.
- 검토할 준비가 된 PR에 공식 Codex Code Review를 활용한다. Codex 리뷰 이후에도 팀원 승인과 CI 결과를 각각 확인한다.

## 구현과 검증

[상세 SPEC](docs/requirements/SPEC.md)과 [기능명세서](docs/requirements/기능명세서.md)의 요구를 Issue에 연결한다. 구현 전에 담당자가 계획을 검토하고, 복잡하거나 다른 기능에 영향을 주는 변경은 상세 설계에 기록한다. 주요 기술 결정은 ADR에 남긴다. 변경에 필요한 테스트를 실행하고 PR에 결과를 기록한다. 구현 방식을 결정하거나 SPEC을 갱신할 때는 [세부 구현과 SPEC 변경 규칙](AGENTS.md#세부-구현과-spec-변경)을 따른다.

문서와 커밋 메시지는 한국어로 작성한다. 코드 명명과 변경 사항은 [네이버 Java 코딩 컨벤션](https://github.com/naver/hackday-conventions-java), [Vue Style Guide](https://vuejs.org/style-guide/), [Conventional Commits](https://www.conventionalcommits.org/), [Google Engineering Practices](https://google.github.io/eng-practices/)의 적용 범위를 따른다.
