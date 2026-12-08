# team12-platform

SSAFY 16기 12팀의 공통 개발 저장소입니다.

## 개발 시작

1. [저장소](https://github.com/ssafy16-team12/team12-platform)와 [개발 보드](https://github.com/orgs/ssafy16-team12/projects/1)가 열리는지 확인합니다. 접근 권한이 없으면 팀장에게 요청합니다.
2. 로컬에서 저장소를 처음 받습니다. 실행에 필요한 도구, `.env` 작성, API와 프런트엔드 실행 확인은 [로컬 개발 환경](infra/README.md)을 따릅니다.

   ```bash
   git clone --branch develop https://github.com/ssafy16-team12/team12-platform.git
   cd team12-platform
   ```

3. [GitHub Projects 사용법](CONTRIBUTING.md#github-projects-사용법)을 보고 개발 보드에서 팀과 합의한 작업을 확인합니다. [기여 안내](CONTRIBUTING.md#이슈와-작업-식별자)에 따라 이슈를 작성하거나 담당 이슈를 사용합니다. 관련 [기능명세서](docs/requirements/기능명세서.md)의 ID와 완료 조건을 확인한 뒤 `develop`에서 작업 브랜치를 만듭니다.
4. 구현과 테스트를 마치면 `develop` 대상 PR을 열고 이슈 번호를 연결합니다. PR 검토부터 병합까지는 [기여 안내](CONTRIBUTING.md#브랜치와-병합)를 따릅니다.

## 작업에 참고할 문서

- [상세 SPEC](docs/requirements/SPEC.md)
  - [6장 데이터 모델·ERD 기준](docs/requirements/SPEC.md#6-데이터-모델-postgresql)에는 팀 ERD를 반영한 PostgreSQL 테이블, 정합성 제약과 DDL이 있습니다.
  - [8장 API 규약](docs/requirements/SPEC.md#8-api)에는 공통 규약, REST 엔드포인트와 WebSocket(STOMP) 메시지가 있습니다.
- [SPEC 요약](docs/requirements/SPEC_요약.md)
- [기능명세서](docs/requirements/기능명세서.md)
- [검증표](docs/requirements/검증표.md)
- [기여 안내](CONTRIBUTING.md)
- [AI 협업 지침](AGENTS.md) · Claude Code는 [CLAUDE.md](CLAUDE.md)에서 같은 지침을 읽습니다. 새 세션에서 `/memory`로 확인할 수 있습니다.
- [백엔드 개발 가이드](docs/conventions/backend-development-guide.md) · [코드 스타일과 검사](docs/conventions/code-style.md)

API와 데이터 모델은 상세 SPEC의 해당 장부터 확인합니다. `docs/api/`, `docs/erd/`, `docs/design/`, `docs/architecture/`는 관련 작업에서 별도 설계 산출물이 필요할 때 사용하는 경로입니다. 백엔드의 빈 도메인 패키지와 `tests/`의 부하·E2E·AI 평가 디렉터리도 기능과 테스트를 추가할 위치입니다. 작업의 구현 범위와 완료 조건은 상세 SPEC, 기능명세서, 담당 이슈에서 확인합니다.

| 항목 | 식별자 |
| --- | --- |
| GitHub Organization | `ssafy16-team12` |
| Repository | `team12-platform` |
| Java Group | `com.team12` |
| Java Package | `com.team12.platform` |
| Java Artifact | `platform` |
| Docker Image | `team12-platform` |
| GitHub Projects | `Team 12 - Development` |
