# 기여 안내

저장소를 처음 받거나 프로젝트 보드 사용법을 확인하려면 [개발 시작 안내](docs/conventions/development-onboarding.md)를 읽습니다.

## 이슈와 작업 식별자

1. [작업 요청 양식](.github/ISSUE_TEMPLATE/work.yml)에서 제목을 `[CHAT] 채팅 접수 구현` 형식으로 작성합니다. 관련 기능 명세 ID, 구현 범위, 완료 조건과 검증 방법을 적습니다. 확정된 담당자는 이슈의 `Assignees`에도 지정합니다.
2. 이슈를 등록하면 작업 제목의 접두사에 따라 도메인 라벨이 자동으로 붙습니다. 팀에서 합의한 우선순위 라벨은 이슈의 `Labels`에서 지정합니다. 도메인은 `AUTH`, `ROOM`, `CHAT`, `QA`, `EVT`, `GIFT`, `NOTI`, `RESULT`, `FE`, `INFRA`, `COMMON`, `DOCS`, `TEST`를 사용합니다. 우선순위는 `P0`, `P1`, `P2`를 사용합니다. [저장소 라벨](https://github.com/ssafy16-team12/team12-platform/labels)
3. 이슈를 등록하면 GitHub가 번호를 자동 발급합니다. 이슈 번호가 `#12`이면 작성자가 도메인과 번호를 합쳐 `CHAT-12`를 작업 ID로 씁니다. 이슈와 PR은 GitHub의 번호 순서를 공유하므로 PR을 열면 별도 번호를 받습니다. 기능명세서의 ID는 이슈와 PR의 관련 기능 항목에 적습니다.

| 항목 | 예시 |
| --- | --- |
| 브랜치 | `feat/CHAT-12-chat-ingestion` |
| 커밋 | `feat(chat): [CHAT-12] 채팅 접수 구현` |
| 일반 PR 제목 | `[CHAT-12] 채팅 접수 구현` |
| PR 본문의 이슈 종료 참조 | `Closes #12` |

### 기능 작업 범위

- 기능명세서의 독립 기능 하나를 이슈 하나와 구현 PR 하나로 진행합니다. 명세서에 독립 항목으로 적힌 서비스 기능과 기술 구현에 이 기준을 적용합니다.
- 포함 요구사항은 상위 기능의 이슈와 PR에 ID를 함께 적고 완료 조건으로 검증합니다. 예를 들어 `AUTH-01`의 포함 요구사항 `AUTH-02`는 같은 이슈와 PR에서 구현·검증합니다.
- 범위를 변경하거나 선행 공통 작업이 필요하면, 구현 전에 필요한 이유와 영향을 설명하고 담당자와 팀장의 확인을 받습니다.

처음 작업 브랜치를 만들 때는 로컬 `develop`을 최신 상태로 맞춥니다. 아래 이름의 `CHAT-12`를 자신의 작업 ID로 바꿉니다.

```bash
git switch develop
git pull --ff-only origin develop
git switch -c feat/CHAT-12-chat-ingestion
```

작업 브랜치를 푸시한 뒤 GitHub에서 대상 브랜치가 `develop`인지 확인하고 PR을 엽니다. [PR 양식](.github/pull_request_template.md)에 작업 ID, 기능 명세 ID, 변경 내용과 테스트 결과를 적습니다. `Closes #12`에는 실제 이슈 번호를 사용합니다. `Closes #번호` 한 건으로 연결한 저장소 내부 PR에는 이슈의 도메인·우선순위 라벨과 담당자가 자동으로 반영됩니다. PR의 `Labels`와 `Assignees`에서 결과를 확인합니다. `develop`에 병합되면 GitHub가 연결된 이슈를 닫습니다.

## 브랜치와 병합

- `develop`은 기본 브랜치이자 개발·통합 브랜치다. 개발 환경에는 `develop`, 운영 환경에는 `main`을 배포한다.
- 일반 작업은 `develop`에서 분기하고 `develop`을 대상으로 PR을 연다. 일반 PR은 Squash Merge, `develop`에서 `main`으로 가는 배포 PR은 Merge Commit을 사용한다.
- 병합 전 작성자 외 팀원 한 명 이상이 승인하고, CI 통과와 리뷰 지적 해결을 확인한다. 일반 작업 브랜치는 병합 후 삭제한다. `develop`과 `main`의 직접 push, force push, 삭제는 금지한다. 긴급하게 `main`을 수정한 내용은 `develop`에도 반영한다.
- `main`과 `develop`에는 PR과 팀원 승인을 요구하는 브랜치 보호가 적용된다. GitHub Actions의 `Required CI`는 변경된 영역의 검사 결과를 모으며, 문서만 바뀐 PR에도 결과가 표시된다. 필수 상태 검사로 등록된 `Required CI`가 통과해야 병합할 수 있다.
- 검토할 준비가 된 PR에 공식 Codex Code Review를 활용한다. Codex 리뷰 이후에도 팀원 승인과 CI 결과를 각각 확인한다.

## 구현과 검증

[상세 SPEC](docs/requirements/SPEC.md)과 [기능명세서](docs/requirements/기능명세서.md)의 요구를 Issue에 연결한다. 구현 전에 담당자가 계획을 검토하고, 복잡하거나 다른 기능에 영향을 주는 변경은 상세 설계에 기록한다. 주요 기술 결정은 ADR에 남긴다. 변경에 필요한 테스트를 실행하고 PR에 결과를 기록한다. 구현 방식을 결정하거나 SPEC을 갱신할 때는 [세부 구현과 SPEC 변경 규칙](AGENTS.md#세부-구현과-spec-변경)을 따른다.

문서와 커밋 메시지는 한국어로 작성한다. 코드 명명과 변경 사항은 [네이버 Java 코딩 컨벤션](https://github.com/naver/hackday-conventions-java), [Vue Style Guide](https://vuejs.org/style-guide/), [Conventional Commits](https://www.conventionalcommits.org/), [Google Engineering Practices](https://google.github.io/eng-practices/)의 적용 범위를 따른다.
