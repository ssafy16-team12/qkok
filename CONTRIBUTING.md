# 기여 안내

## 이슈와 작업 식별자

1. [작업 요청 양식](.github/ISSUE_TEMPLATE/work.yml)에서 제목을 `[CHAT] 채팅 접수 구현` 형식으로 작성합니다. 관련 MVP 기능 ID, 구현 범위, 완료 조건과 검증 방법을 적습니다. 팀장과 합의한 작업 단위로 기능을 묶고, 확정된 담당자는 이슈의 `Assignees`에도 지정합니다.
2. 이슈의 `Labels`에서 제목 접두사와 같은 도메인 라벨과 팀에서 합의한 우선순위 라벨을 지정합니다. 양식은 라벨을 자동으로 붙이지 않습니다. 도메인은 `AUTH`, `ROOM`, `CHAT`, `QA`, `EVT`, `GIFT`, `NOTI`, `RESULT`, `FE`, `INFRA`, `COMMON`, `DOCS`, `TEST`를 사용합니다. 우선순위는 `P0`, `P1`, `P2`를 사용합니다. [저장소 라벨](https://github.com/ssafy16-team12/team12-platform/labels)
3. 이슈를 등록하면 GitHub가 번호를 자동 발급합니다. 이슈 번호가 `#12`이면 작성자가 도메인과 번호를 합쳐 `CHAT-12`를 작업 ID로 씁니다. 이슈와 PR은 GitHub의 번호 순서를 공유하므로 PR을 열면 별도 번호를 받습니다. 기능명세서의 ID는 이슈와 PR의 관련 기능 항목에 적습니다.

| 항목 | 예시 |
| --- | --- |
| 브랜치 | `feat/CHAT-12-chat-ingestion` |
| 커밋 | `feat(chat): [CHAT-12] 채팅 접수 구현` |
| 일반 PR 제목 | `[CHAT-12] 채팅 접수 구현` |
| PR 본문의 이슈 종료 참조 | `Closes #12` |

처음 작업 브랜치를 만들 때는 로컬 `develop`을 최신 상태로 맞춥니다. 아래 이름의 `CHAT-12`를 자신의 작업 ID로 바꿉니다.

```bash
git switch develop
git pull --ff-only origin develop
git switch -c feat/CHAT-12-chat-ingestion
```

작업 브랜치를 푸시한 뒤 GitHub에서 대상 브랜치가 `develop`인지 확인하고 PR을 엽니다. [PR 양식](.github/pull_request_template.md)에 작업 ID, 기능 명세 ID, 변경 내용과 테스트 결과를 적습니다. `Closes #12`에는 실제 이슈 번호를 사용합니다. `develop`에 병합되면 GitHub가 연결된 이슈를 닫습니다.

## GitHub Projects 사용법

[Team 12 - Development](https://github.com/orgs/ssafy16-team12/projects/1)는 팀 이슈의 담당자, 우선순위와 진행 상태를 확인하는 비공개 보드입니다. 작업 제목·범위·완료 조건은 카드 제목을 눌러 연결된 이슈에서 확인합니다.

1. 저장소에서 작업 이슈를 만들면 보드에 자동 등록되고 상태는 `Backlog`로 시작합니다. 카드가 보이지 않으면 보드의 필터를 지운 뒤 다시 확인합니다. 누락된 이슈는 해당 이슈의 `Projects`에서 `Team 12 - Development`를 선택해 추가할 수 있습니다.
2. 카드 제목을 누르면 상세 화면이 열립니다. 팀에서 확정한 담당자는 `Assignees`에서 지정합니다. 우선순위를 정했다면 오른쪽 `Projects → Team 12 - Development → Priority`에서 `P0`, `P1`, `P2` 중 합의한 값을 선택하고, 이슈의 `Labels`에도 같은 우선순위가 지정됐는지 확인합니다.
3. 상태는 보드에서 카드를 옆 열로 끌어 옮기거나, 카드 상세 오른쪽의 `Projects → Team 12 - Development → Status`에서 변경합니다.

| 상태 | 언제 사용하나요? |
| --- | --- |
| `Backlog` | 새로 등록됐거나 작업 순서를 정하는 중일 때 자동으로 여기에 들어갑니다. |
| `To Do` | 팀이 이번에 진행하기로 정했으면 옮깁니다. |
| `In Progress` | 담당자가 작업을 시작할 때 옮깁니다. 이슈에 PR을 연결하면 자동으로 이 상태가 됩니다. |
| `In Review` | PR을 검토할 준비가 되면 담당자가 직접 옮기고 리뷰를 요청합니다. |
| `Done` | `develop`에 병합하면 `Closes #이슈번호`로 연결된 이슈가 닫히고 보드의 카드도 자동으로 이동합니다. 카드를 직접 `Done`으로 옮겨도 이슈가 닫히므로 완료 조건을 충족한 뒤에만 옮깁니다. |

[온보딩 이슈 #9](https://github.com/ssafy16-team12/team12-platform/issues/9)의 활동 기록에서 [PR #10](https://github.com/ssafy16-team12/team12-platform/pull/10) 연결로 카드가 `Backlog`에서 `In Progress`로 바뀐 예를 확인할 수 있습니다. [프로젝트 자동화 설정](https://github.com/orgs/ssafy16-team12/projects/1/workflows)

## 브랜치와 병합

- `develop`은 기본 브랜치이자 개발·통합 브랜치다. 개발 환경에는 `develop`, 운영 환경에는 `main`을 배포한다.
- 일반 작업은 `develop`에서 분기하고 `develop`을 대상으로 PR을 연다. 일반 PR은 Squash Merge, `develop`에서 `main`으로 가는 배포 PR은 Merge Commit을 사용한다.
- 병합 전 작성자 외 팀원 한 명 이상이 승인하고, CI 통과와 리뷰 지적 해결을 확인한다. 일반 작업 브랜치는 병합 후 삭제한다. `develop`과 `main`의 직접 push, force push, 삭제는 금지한다. 긴급하게 `main`을 수정한 내용은 `develop`에도 반영한다.
- GitHub Free의 Private 저장소에서는 필수 승인과 상태 검사를 강제할 수 없다. 병합하는 팀원이 PR 체크리스트에서 확인한다.
- 검토할 준비가 된 PR에 공식 Codex Code Review를 활용한다. Codex 리뷰 이후에도 팀원 승인과 CI 결과를 각각 확인한다.

## 구현과 검증

[상세 SPEC](docs/requirements/SPEC.md)과 [기능명세서](docs/requirements/기능명세서.md)의 요구를 Issue에 연결한다. 구현 전에 담당자가 계획을 검토하고, 복잡하거나 다른 기능에 영향을 주는 변경은 상세 설계에 기록한다. 주요 기술 결정은 ADR에 남긴다. 변경에 필요한 테스트를 실행하고 PR에 결과를 기록한다. 구현 방식을 결정하거나 SPEC을 갱신할 때는 [세부 구현과 SPEC 변경 규칙](AGENTS.md#세부-구현과-spec-변경)을 따른다.

문서와 커밋 메시지는 한국어로 작성한다. 코드 명명과 변경 사항은 [네이버 Java 코딩 컨벤션](https://github.com/naver/hackday-conventions-java), [Vue Style Guide](https://vuejs.org/style-guide/), [Conventional Commits](https://www.conventionalcommits.org/), [Google Engineering Practices](https://google.github.io/eng-practices/)의 적용 범위를 따른다.
