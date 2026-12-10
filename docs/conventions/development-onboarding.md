# 개발 시작 안내

## 개발 시작

1. [저장소](https://github.com/ssafy16-team12/team12-platform)와 [개발 보드](https://github.com/orgs/ssafy16-team12/projects/1)가 열리는지 확인합니다. 접근 권한이 없으면 팀장에게 요청합니다.
2. 로컬에서 저장소를 처음 받습니다. 실행에 필요한 도구, `.env` 작성, API와 프런트엔드 실행 확인은 [로컬 개발 환경](../../infra/README.md)을 따릅니다.

   ```bash
   git clone --branch develop https://github.com/ssafy16-team12/team12-platform.git
   cd team12-platform
   ```

3. 백엔드 담당 파트는 [백엔드 파트 분담](team-responsibilities.md)에서 확인합니다. 다른 파트와 합의하거나 선행 정보가 필요하면 같은 문서의 [파트 간 협업 안내](team-responsibilities.md#파트-간-합의와-선행-의존성)를 따릅니다. [GitHub Projects 사용법](#github-projects-사용법)을 보고 개발 보드에서 팀과 합의한 작업을 확인합니다. [기여 안내](../../CONTRIBUTING.md#이슈와-작업-식별자)에 따라 이슈를 작성하거나 담당 이슈를 사용합니다. 관련 [기능명세서](../requirements/기능명세서.md)의 ID와 완료 조건을 확인한 뒤 `develop`에서 작업 브랜치를 만듭니다.
4. 구현과 테스트를 마치면 `develop` 대상 PR을 열고 이슈 번호를 연결합니다. PR 검토부터 병합까지는 [기여 안내](../../CONTRIBUTING.md#브랜치와-병합)를 따릅니다.

## GitHub Projects 사용법

[Team 12 - Development](https://github.com/orgs/ssafy16-team12/projects/1)는 팀 이슈의 담당자, 우선순위와 진행 상태를 확인하는 비공개 보드입니다. 작업 제목·범위·완료 조건은 카드 제목을 눌러 연결된 이슈에서 확인합니다.

1. 저장소에서 작업 이슈를 만들면 보드에 자동 등록되고 상태는 `Backlog`로 시작합니다. 카드가 보이지 않으면 보드의 필터를 지운 뒤 다시 확인합니다. 누락된 이슈는 해당 이슈의 `Projects`에서 `Team 12 - Development`를 선택해 추가할 수 있습니다.
2. 카드 제목을 누르면 상세 화면이 열립니다. 팀에서 확정한 담당자는 이슈의 `Assignees`에서 지정합니다. `Closes #번호`로 연결한 저장소 내부 PR에는 확정된 이슈의 라벨과 담당자가 자동으로 반영됩니다. 우선순위를 정했다면 오른쪽 `Projects → Team 12 - Development → Priority`에서 `P0`, `P1`, `P2` 중 합의한 값을 선택하고, 이슈의 `Labels`에도 같은 우선순위가 지정됐는지 확인합니다.
3. 상태는 보드에서 카드를 옆 열로 끌어 옮기거나, 카드 상세 오른쪽의 `Projects → Team 12 - Development → Status`에서 변경합니다.

| 상태 | 언제 사용하나요? |
| --- | --- |
| `Backlog` | 새 이슈는 자동으로 이 상태에서 시작합니다. 이번 작업 범위를 정하기 전까지 여기에 둡니다. |
| `To Do` | 팀이 이번에 진행하기로 정했으면 옮깁니다. |
| `In Progress` | 담당자가 작업을 시작할 때 옮깁니다. 이슈에 PR을 연결하면 자동으로 이 상태가 됩니다. |
| `In Review` | PR을 검토할 준비가 되면 담당자가 직접 옮기고 리뷰를 요청합니다. |
| `Done` | `develop`에 병합하면 `Closes #이슈번호`로 연결된 이슈가 닫히고 보드의 카드도 자동으로 이동합니다. 카드를 직접 `Done`으로 옮겨도 이슈가 닫히므로 완료 조건을 충족한 뒤에만 옮깁니다. |

[온보딩 이슈 #9](https://github.com/ssafy16-team12/team12-platform/issues/9)의 활동 기록에서 [PR #10](https://github.com/ssafy16-team12/team12-platform/pull/10) 연결로 카드가 `Backlog`에서 `In Progress`로 바뀐 예를 확인할 수 있습니다. [프로젝트 자동화 설정](https://github.com/orgs/ssafy16-team12/projects/1/workflows)

## Mattermost 리뷰 알림

같은 저장소에서 `develop`이나 `main`을 대상으로 리뷰 가능한 PR을 열거나 Draft를 `Ready for review`로 바꾸면 GitHub가 리뷰 요청을 확인합니다. 직접 지정한 리뷰어가 없으면 PR 작성자를 뺀 두 팀원 중 한 명에게 랜덤으로 리뷰를 요청합니다. 리뷰 요청 대상이 바쁘면 작성자 외 저장소 `Write` 권한이 있는 다른 팀원이 승인해도 됩니다.

팀 채널에는 PR 제목과 링크, 작성자, 대상 브랜치, 리뷰 요청 대상의 GitHub 아이디가 표시됩니다. 리뷰를 이미 제출한 팀원이 있으면 그 아이디를 표시합니다. 알림과 리뷰 요청은 PR 필수 CI와 별도로 실행됩니다.

저장소 관리자는 GitHub Actions 변수 `PR_REVIEWER_LOGINS`에 팀원 3명의 GitHub 아이디를 쉼표로 구분해 등록합니다. [Mattermost 웹훅 설정](https://docs.mattermost.com/integrations-guide/incoming-webhooks)에서 팀 채널에 고정된 Incoming Webhook을 만들고, URL을 GitHub Actions Secret `MATTERMOST_WEBHOOK_URL`로 저장합니다.

## 작업에 참고할 문서

- [상세 SPEC](../requirements/SPEC.md)
  - [6장 데이터 모델·ERD 기준](../requirements/SPEC.md#6-데이터-모델-postgresql)에는 팀 ERD를 반영한 PostgreSQL 테이블, 정합성 제약과 DDL이 있습니다.
  - [8장 API 규약](../requirements/SPEC.md#8-api)에는 공통 규약, REST 엔드포인트와 WebSocket(STOMP) 메시지가 있습니다.
- [SPEC 요약](../requirements/SPEC_요약.md)
- [기능명세서](../requirements/기능명세서.md)
- [검증표](../requirements/검증표.md)
- [기여 안내](../../CONTRIBUTING.md)
- [AI 협업 지침](../../AGENTS.md) · Claude Code는 [CLAUDE.md](../../CLAUDE.md)에서 같은 지침을 읽습니다. 새 세션에서 `/memory`로 확인할 수 있습니다.
- [백엔드 개발 가이드](backend-development-guide.md) · [코드 스타일과 검사](code-style.md)

API와 데이터 모델은 상세 SPEC의 해당 장부터 확인합니다. `docs/api/`, `docs/erd/`, `docs/design/`, `docs/architecture/`는 관련 작업에서 별도 설계 산출물이 필요할 때 사용하는 경로입니다. 백엔드의 빈 도메인 패키지와 `tests/`의 부하·E2E·AI 평가 디렉터리도 기능과 테스트를 추가할 위치입니다. 작업의 구현 범위와 완료 조건은 상세 SPEC, 기능명세서, 담당 이슈에서 확인합니다.

<!-- GitHub 및 Mattermost 리뷰 요청 검증용 임시 PR입니다. -->
