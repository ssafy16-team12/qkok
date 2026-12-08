# 로컬 개발 환경

필요한 도구는 Java 21, Node.js 24와 Docker Compose입니다. 셸에서 `java -version`, `node --version`, `docker compose version`으로 확인합니다.

1. 루트의 `.env.example`을 `.env`로 복사합니다. PostgreSQL, Redis, MinIO의 로컬 값을 채우세요. MinIO 사용자 이름은 3자 이상, 비밀번호는 8자 이상으로 설정합니다.
2. 루트에서 `docker compose up --build -d`를 실행합니다. `docker compose ps`와 필요한 서비스의 로그로 기동을 확인합니다. 서비스 포트는 로컬에서만 접근할 수 있습니다.
3. 백엔드를 실행할 셸에 `DB_PASSWORD`, `REDIS_PASSWORD`를 Compose와 같은 값으로 설정합니다. 기본 DB 이름·사용자 또는 호스트 포트를 바꿨다면 `DB_URL`, `DB_USERNAME`, `REDIS_PORT`를 맞춥니다.
4. `backend/`에서 `SPRING_PROFILES_ACTIVE=api,local`, `FLYWAY_ENABLED=true`를 환경 변수로 설정한 후 `./gradlew bootRun`을 실행합니다. PowerShell에서는 `.\gradlew.bat bootRun`을 사용합니다. 다른 프로세스에서는 Flyway를 켜지 않습니다. API 상태는 `http://localhost:8080/actuator/health`에서 확인합니다.
5. `frontend/`에서 `npm ci`와 `npm run dev`를 실행합니다.

| 백엔드 역할 | `SPRING_PROFILES_ACTIVE` | 추가 환경 변수 |
| --- | --- | --- |
| API | `api,local` | 로컬 마이그레이션 담당 API 한 곳에만 `FLYWAY_ENABLED=true` |
| Chat | `chat,local` | API와 함께 기동할 경우 `SERVER_PORT=8081` |
| Worker | `persister,classifier,push,local` | `SPRING_MAIN_WEB_APPLICATION_TYPE=none` |

`backend/`에서 `./gradlew build`로 Checkstyle과 테스트를 실행합니다. `frontend/`에서 `npm run lint`, `npm run format:check`, `npm test`, `npm run build`를 실행합니다. Jib의 `jibDockerBuild`는 로컬 Docker에 `team12-platform:local` 이미지를 만듭니다. Docker 엔진 없이 이미지 파일만 만들려면 `jibBuildTar`를 실행합니다.

MinIO는 공식 소스의 고정 커밋으로 로컬에서 빌드합니다. 최초 빌드에는 공개 Go 의존성 다운로드가 필요합니다. 백엔드의 `local,classifier` 프로필은 고정 문장과 재현 가능한 16차원 테스트 벡터를 제공합니다. 실제 모델 응답 스키마, 벡터 차원, 임계값은 담당자가 검증 후 확정합니다.

Private 저장소의 기본 제공량과 초과 사용 차단을 확인하면 저장소 변수 `TEAM12_CI_ENABLED=true`로 PR 검사를 활성화할 수 있습니다. 백엔드 CI는 PostgreSQL과 Redis를 기동해 마이그레이션과 연결을 검증합니다. MinIO 검증은 Compose 또는 MinIO 설정이 바뀐 PR에서 실행합니다.
