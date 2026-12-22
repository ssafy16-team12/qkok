# 로컬 개발 환경

아래 개발용 `local` 프로필은 실제 GMS 스케줄러를 실행하지 않습니다.

## 준비

Java 21(JDK), Node.js 24와 Docker Compose를 준비합니다. Docker Desktop을 사용하면 엔진이 실행 중인지 확인합니다.

```text
java -version
node --version
docker compose version
```

저장소 루트에서 `.env.example`을 `.env`로 복사합니다. 최초 설정에 한해 PowerShell에서는 `Copy-Item .env.example .env`, Bash에서는 `cp .env.example .env`를 사용합니다. 이미 `.env`가 있으면 기존 파일을 사용합니다. `DB_PASSWORD`, `REDIS_PASSWORD`, `MINIO_ROOT_USER`, `MINIO_ROOT_PASSWORD`에 로컬 값을 설정하세요. MinIO 사용자 이름은 3자 이상, 비밀번호는 8자 이상입니다. `.env`는 개인 로컬 설정이며 Git에서 제외됩니다.

## 인프라와 앱 실행

1. 저장소 루트에서 아래 명령을 실행합니다. `docker compose ps`에서 PostgreSQL·Redis·MinIO가 모두 `healthy`인지 확인합니다. 상태가 아직 `starting`이면 잠시 후 다시 확인하고, 실패한 서비스는 `docker compose logs <서비스명>`으로 원인을 확인합니다.

   ```bash
   docker compose up --build -d
   docker compose ps
   ```

2. 별도 터미널에서 API를 실행합니다. Spring Boot가 사용할 `DB_PASSWORD`와 `REDIS_PASSWORD`를 같은 터미널에 `.env`와 동일하게 설정합니다. 아래 PowerShell 명령의 입력창에 `.env`에 적은 두 값을 입력합니다. Bash에서는 `export 변수명='값'`으로 설정하고 `./gradlew bootRun`을 실행합니다.

   ```powershell
   $dbPassword = Read-Host 'DB_PASSWORD' -AsSecureString
   $redisPassword = Read-Host 'REDIS_PASSWORD' -AsSecureString
   $env:DB_PASSWORD = [System.Net.NetworkCredential]::new('', $dbPassword).Password
   $env:REDIS_PASSWORD = [System.Net.NetworkCredential]::new('', $redisPassword).Password
   $env:SPRING_PROFILES_ACTIVE = 'api,local'
   $env:FLYWAY_ENABLED = 'true'
   cd backend
   .\gradlew.bat bootRun
   ```

   [API 상태 주소](http://localhost:8080/actuator/health)에서 `"status":"UP"`을 확인합니다. DB 이름·사용자나 호스트 포트를 바꾼 경우 앱의 `DB_URL`, `DB_USERNAME`, `REDIS_PORT`도 맞춥니다.

3. 저장소 루트에서 새 터미널을 열어 프런트엔드를 실행합니다. 터미널에 표시된 `Local` 주소를 브라우저에서 열어 화면을 확인합니다. PowerShell에서는 `npm.cmd`로 같은 명령을 실행할 수 있습니다.

   ```bash
   cd frontend
   npm ci
   npm run dev
   ```

### 쿠폰 이미지 저장소 (선택)

쿠폰 이미지 업로드·서명 URL을 로컬에서 확인할 때만 API 터미널에 아래 값을 추가합니다. `.env`에서 `MINIO_HOST_PORT`를 바꿨다면 같은 터미널에 그 값을 설정해 `S3_ENDPOINT`가 실제 MinIO 포트를 사용하게 합니다. 접근 키는 `.env`의 MinIO 계정과 같게 설정하고, 버킷은 앱 기동 시 생성됩니다. 운영에서는 `S3_ENDPOINT`와 접근 키를 설정하지 않고 IAM 역할을 사용합니다.

```bash
export COUPON_STORAGE_ENABLED=true S3_BUCKET=qkok-coupons AWS_REGION=us-east-1
export S3_ENDPOINT="http://127.0.0.1:${MINIO_HOST_PORT:-9000}" S3_CREATE_BUCKET=true
export S3_ACCESS_KEY='MINIO_ROOT_USER 값' S3_SECRET_KEY='MINIO_ROOT_PASSWORD 값'
```

보관 기한이 지난 쿠폰 이미지 정리(OPS-08)를 확인하려면 Worker 터미널에도 같은 값을 설정합니다. 정리 작업은 `persister` 역할에서 저장소가 켜졌을 때만 실행되며, 주기는 `COUPON_RETENTION_INTERVAL`(기본 `PT1H`)로 바꿀 수 있습니다. 버킷 생성은 API에서 하므로 Worker에는 `S3_CREATE_BUCKET`을 넣지 않아도 됩니다.

### AI 답변 초안 저장소 MySQL (선택)

호스트 AI 답변 초안(F1310)을 켤 때만 필요합니다. 초안 기록은 MySQL에 MyBatis로 저장하고, 다른 데이터는 그대로 PostgreSQL을 씁니다. MySQL은 Compose의 `ai` 프로필이라 기본 `docker compose up`에서는 뜨지 않습니다. `.env`에 `MYSQL_PASSWORD`를 넣은 뒤 서비스 이름을 지정해 띄웁니다. 3306 포트를 이미 쓰고 있으면 `MYSQL_HOST_PORT`를 바꿉니다.

```bash
docker compose up -d --wait mysql
```

API 터미널에 아래 값을 추가합니다. 마이그레이션은 PostgreSQL과 같이 `FLYWAY_ENABLED=true`인 API에서만 실행되고, 위치는 `db/mysql`입니다. `local` 프로필은 외부 AI 대신 고정 초안을 돌려줍니다. 실제 초안은 `GMS_ENABLED=true`와 `GMS_KEY`가 필요하고, 둘 다 없으면 요청이 503 `AI_UNAVAILABLE`로 거절됩니다.

```bash
export ANSWER_DRAFT_ENABLED=true MYSQL_PASSWORD='.env의 MYSQL_PASSWORD 값'
export MYSQL_URL="jdbc:mysql://localhost:${MYSQL_HOST_PORT:-3306}/qkok_ai?connectTimeout=3000&socketTimeout=5000"
```

## 역할별 실행과 검사

| 백엔드 역할 | `SPRING_PROFILES_ACTIVE` | 추가 환경 변수 |
| --- | --- | --- |
| API | `api,local` | 로컬 마이그레이션 담당 API 한 곳에만 `FLYWAY_ENABLED=true` |
| Chat | `chat,local` | API와 함께 기동할 경우 `SERVER_PORT=8081`. 아래 Chat 필수 설정 |
| Worker | `persister,classifier,push,local` | `SPRING_MAIN_WEB_APPLICATION_TYPE=none` |

Chat 역할은 WebSocket 연결을 JWT 쿠키로 인증하므로 아래 설정 없이는 시작하지 않습니다. JWT 값은 로그인을 발급하는 API와 같아야 하고, 공개 JWKS는 API 발급 키와 짝인 공개키만 담은 파일입니다.

| 환경 변수 | 예시 | 의미 |
| --- | --- | --- |
| `QKOK_AUTH_JWT_ENABLED` | `true` | JWT 검증 활성화 |
| `QKOK_AUTH_JWT_ISSUER`, `QKOK_AUTH_JWT_AUDIENCE` | API와 같은 값 | 발급자와 대상 |
| `QKOK_AUTH_JWT_MAX_LIFETIME` | `15m` | 토큰 최대 수명. API와 같은 값 |
| `QKOK_AUTH_JWT_PUBLIC_KEYS` | `file:/절대경로/jwks.json` | API 발급 키의 공개 JWKS 위치 |
| `QKOK_CHAT_ALLOWED_ORIGINS` | `http://localhost:5173` | 화면을 여는 출처. 여러 개면 쉼표로 구분. 비우거나 `*`이면 시작하지 않음 |

`backend/`에서 `./gradlew build`로 Checkstyle과 테스트를 실행합니다. `frontend/`에서 `npm run lint`, `npm run format:check`, `npm test`, `npm run build`를 실행합니다. Jib의 `jibDockerBuild`는 로컬 Docker에 `team12-platform:local` 이미지를 만듭니다. Docker 엔진 없이 이미지 파일만 만들려면 `jibBuildTar`를 실행합니다.

MinIO는 공식 소스의 고정 커밋으로 로컬에서 빌드합니다. 최초 빌드에는 공개 Go 의존성 다운로드가 필요합니다. 백엔드의 `local,classifier` 프로필은 고정 문장과 재현 가능한 16차원 테스트 벡터를 제공합니다. 실제 모델 응답 스키마, 벡터 차원, 임계값은 담당자가 검증 후 확정합니다.

Private 저장소의 기본 제공량과 초과 사용 차단을 확인하면 저장소 변수 `TEAM12_CI_ENABLED=true`로 PR 검사를 활성화할 수 있습니다. 백엔드 CI는 PostgreSQL·Redis·MinIO를 기동해 마이그레이션, 연결과 쿠폰 이미지 저장소를 검증합니다. MinIO 검증은 Compose 또는 MinIO 설정이 바뀐 PR에서 실행합니다.
