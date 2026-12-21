# AWS 없이 큐콕 시연하기

Linux 한 대에서 실행한다. 개발용 `.env`와 `local` 프로필은 읽지 않는다. Docker Compose는 PostgreSQL 16(pgvector)·Redis 7·MinIO를 실행하고, [실행기](demo.py)는 같은 Java 21 JAR을 역할별 프로세스로 실행한다. 화면과 HTTPS 프록시는 별도 실행한다.

| 모드 | 용도 | 실행 역할 | 외부 서비스 |
| --- | --- | --- | --- |
| `show` | 실제 기능 촬영 | API, Chat, Persister, Classifier, Push | Google OAuth, GMS, 브라우저 Push 서비스. 쿠폰은 로컬 MinIO |
| `load` | 격리된 채팅 부하 측정 | API, Chat, Persister, Classifier | 발급기 쿠키 전용. GMS·Push·쿠폰 저장소 비활성화 |

**시연과 부하를 섞지 않는다.** GMS를 끄더라도 분류 후보가 DB에 남는다. 같은 DB로 모델을 다시 켜면 이전 후보까지 처리해 대기 시간과 크레딧 사용량에 영향을 준다. 모드마다 Compose 프로젝트·볼륨·DB 표식·JWT 키를 분리한다. 포트가 같아 한 번에 하나만 실행한다.

## 1. 처음 한 번 준비

Docker Compose v2, JDK 21, Python 3.12, Caddy, 신뢰하는 localhost 인증서가 필요하다. [제너레이터 로컬 안내](https://github.com/ssafy16-team12/qkok-traffic-generator/blob/main/tools/local/README.md)의 Caddyfile을 그대로 쓴다. 예시는 두 저장소를 이웃 폴더에 둔다. Git 밖에 홈을 둔 전용 로컬 계정에서 실행한다. 홈 경로는 영문·숫자·점·밑줄·하이픈만 사용한다.

큐콕 루트에서 시작한다. 새 터미널에서는 아래 변수와 가상환경을 다시 설정한다.

```bash
export QKOK="$PWD"
export TG="$(cd ../qkok-traffic-generator && pwd)"
export QKOK_BOOT_JAR="$QKOK/backend/build/libs/platform.jar"
export MODE=show  # 독립 부하 시험은 load
export DEMO="$HOME/.qkok-demo/$MODE"
export PG_CONTAINER="qkok-demo-$MODE-postgres-1"
umask 077
python3 -m venv "$HOME/.qkok-demo/venv"
source "$HOME/.qkok-demo/venv/bin/activate"
python -m pip install -e "$TG" minio==7.2.20
(cd backend && ./gradlew bootJar)
python infra/demo/demo.py "$MODE" init
python infra/demo/demo.py "$MODE" up
```

- `init`은 모드별 `settings.env`(600)에 임의의 인프라 비밀번호를 한 번만 만든다. 다시 실행해도 덮어쓰지 않는다. 볼륨을 유지하는 동안 이 파일을 보존한다.
- `up`은 [기존 Compose](../../compose.yml)를 별도 프로젝트로 실행한 뒤 웹 포트를 열지 않는 임시 API 프로세스로 Flyway를 적용하고 종료한다. 첫 MinIO 빌드는 인터넷 연결이 필요하다.
- PostgreSQL `5432`, Redis `6379`, MinIO `9000`(관리 화면 `58446`)은 루프백 전용이다. 기존 개발 컨테이너가 포트를 점유했다면 먼저 그 환경에서 안전하게 중지한다. 기존 DB를 삭제하지 않는다.
- `show`에서만 아래 명령으로 비공개 버킷 `qkok-demo-coupons`와 서버·시드 전용 계정을 만든다. 접속 정보는 `$DEMO/storage.json`에 저장한다. 서버는 `http://127.0.0.1:9000`, `us-east-1`, 경로 방식 서명 URL을 사용한다. MinIO 관리자 키는 Java 프로세스에 전달하지 않는다.

```bash
python infra/demo/storage.py  # show 전용
```

## 2. 제너레이터 연동 준비

각 모드의 **새 DB에서 한 번만** 실행한다. SQL은 신뢰하는 제너레이터 체크아웃에서 확인한 뒤 적용한다. 두 SQL은 각각 전용 권한과 회차 관리 정보를 만든다. `\password` 프롬프트에 시드 계정 전용 비밀번호를 지정한다.

```bash
docker exec -i "$PG_CONTAINER" psql -X -v ON_ERROR_STOP=1 -U platform -d qkok_demo < "$TG/tools/bootstrap.sql"
docker exec -i "$PG_CONTAINER" psql -X -v ON_ERROR_STOP=1 -U platform -d qkok_demo < "$TG/tools/takes.sql"
docker exec -it "$PG_CONTAINER" psql -U platform -d qkok_demo -c '\password qkok_seed'
read -rsp 'qkok_seed 비밀번호 ' QKOK_DEMO_PGPASSWORD; echo
export QKOK_DEMO_PGPASSWORD
JDK_JAVA_OPTIONS="-Duser.home=$DEMO" bash "$TG/tools/issuer/run.sh" init https://localhost:58443
qkok-seed doctor
```

발급기는 DB 표식과 HTTPS 출처에 묶인다. `init`과 `issue`에 같은 `-Duser.home`을 지정한다. 서버 실행기는 발급기 파일과 현재 DB의 표식을 대조한다. 서버 전용 [발급기 안내](https://github.com/ssafy16-team12/qkok-traffic-generator/blob/main/tools/issuer/README.md)를 따른다. 클라이언트에는 만료가 짧은 TSV만 전달한다.

## 3. 외부 서비스와 역할 설정

`show`의 `$DEMO/settings.env`를 안전한 편집기로 연다. 한 줄에 `이름=값`을 적는다. 따옴표·`export`·셸 치환은 사용하지 않는다. `load`는 이 단계가 필요 없다.

| 이름 | 설정 |
| --- | --- |
| `QKOK_AUTH_GOOGLE_CLIENTID`, `QKOK_AUTH_GOOGLE_CLIENTSECRET` | 시연용 OAuth 앱. 승인된 리디렉션 URI는 `https://localhost:58443/login/oauth2/code/google` |
| `GMS_KEY` | 분류기에만 주입한다. `@env`로 적으면 실행 셸의 `GMS_KEY`를 사용한다. `classifier`에 `local`을 함께 켜면 실제 모델 스케줄러가 꺼진다 |
| `VAPID_PUBLIC_KEY`, `VAPID_PRIVATE_KEY`, `VAPID_SUBJECT` | 같은 쌍의 Base64URL 키와 연락처(`mailto:...`). 필요 시 비공개 터미널에서 `npx web-push generate-vapid-keys`로 생성한다. 공개키 API와 발송기가 같은 쌍을 사용한다 |
| `HTTPS_PROXY` | 보통 빈 값. 외부 통신에 프록시가 필요한 경우에만 신뢰하는 `http://호스트:포트`를 명시한다. Java가 해당 CA를 신뢰해야 한다. 인증서 검증은 유지한다 |

API와 Chat은 같은 공개키와 Redis를 사용한다. 로그인 서명 설정은 API에만 전달한다. 각 역할에 넘기는 환경 변수를 제한하지만 같은 OS 계정의 프로세스끼리 파일 접근을 격리하지는 않는다. 비밀 파일, 쿠키, 로그를 Git·영상·보고서에 넣지 않는다.

## 4. 기동 및 촬영

이후에는 `init`과 최초 SQL을 건너뛴다. 버전을 바꾼 경우 JAR을 다시 빌드하고 `up`을 실행한다.

```bash
python infra/demo/demo.py "$MODE" up
python infra/demo/demo.py "$MODE" check
python infra/demo/demo.py "$MODE" run
```

`check`는 시작 전 설정·포트·DB 표식을 확인한다. `run`은 프로세스별 PID를 출력하며 **백엔드 시작 완료**가 나올 때까지 기다린다. 기존 JWT·CSRF·Origin 검사를 유지한다. 비로그인 `/api/me`는 401, `/api/push/vapid-public-key`는 show 200, load 503이어야 한다. Push 전용 실행기의 스레드는 데몬이므로 웹 서버가 없는 워커에는 `spring.main.keep-alive=true`를 지정한다. 한 역할이 종료되면 나머지도 정리한다.

별도 터미널에서 Caddy와 화면을 시작한다. `QKOK_LOCAL_CERT`와 `QKOK_LOCAL_KEY`에 localhost 인증서와 개인키 경로를 지정한다. 로컬 CA를 사용하는 경우 브라우저와 제너레이터가 발급 CA를 신뢰하도록 한다.

```bash
caddy run --config "$TG/tools/local/Caddyfile"
```

`https://localhost:58443`에서 `/api/*`, `/oauth2/*`, `/login/*`는 API 58441, `/ws`는 Chat 58442, 나머지는 화면 5173으로 연결된다. 이 구성은 같은 PC에서만 사용한다. 스마트폰의 localhost에는 연결되지 않는다.

1. **show**에서 실제 호스트로 로그인한다. 실제 행사 생성 과정을 찍을 때는 서비스에서 직접 생성한다. 제너레이터의 회차 기반 로그인을 쓸 때는 별도 회차를 준비한다. `demo.example.yaml`을 복사한 `demo.local.yaml`에 실제 호스트 번호, 참여자 수, 경품을 설정한다.
2. **load**는 실제 OAuth 대신 발급기만 쓰므로 [부하 전용 초기 데이터](#load-전용-행사-준비)에서 호스트를 먼저 등록한다. `demo.local.yaml`의 `giveaways`는 빈 목록으로 둔다.
3. 제너레이터 서버 터미널에서 시드 계정 비밀번호를 다시 읽어 환경 변수로 내보낸 뒤 새 회차 이름으로 실행한다.

```bash
cd "$TG"
export TAKE=day-1
qkok-seed demo --take "$TAKE" --apply
qkok-seed doctor --take "$TAKE"
```

4. show에서는 호스트가 직접 행사를 시작한다. LIVE 상태에서 사전 준비한 경품을 쓰는 경우에만 아래 명령을 실행한다. 서비스 화면에서 같은 경품을 중복 등록하지 않는다.

```bash
export QKOK_DEMO_MINIO_ACCESS="$(python -c 'import json,sys;print(json.load(open(sys.argv[1]))["QKOK_DEMO_MINIO_ACCESS"])' "$DEMO/storage.json")"
export QKOK_DEMO_MINIO_SECRET="$(python -c 'import json,sys;print(json.load(open(sys.argv[1]))["QKOK_DEMO_MINIO_SECRET"])' "$DEMO/storage.json")"
qkok-seed prizes --take "$TAKE" --apply
unset QKOK_DEMO_MINIO_ACCESS QKOK_DEMO_MINIO_SECRET
```

5. 촬영 직전에 회차 인원수만큼 발급한다. 예시는 12명이다. 발급 후 15분 안에 입장과 촬영을 마친다. 이전 TSV가 남으면 재발급이 거부된다. 전달·촬영을 마치면 각 장비에서 이 파일을 안전하게 삭제한다. 삭제 후에도 이미 전달한 쿠키는 만료 전까지 유효하다.

```bash
JDK_JAVA_OPTIONS="-Duser.home=$DEMO" bash tools/issuer/run.sh issue "$TAKE" 12
unset QKOK_DEMO_PGPASSWORD
```

6. 전용 클라이언트 계정 홈에 `$DEMO/.qkok-demo-cookies.tsv`만 권한 600으로 전달한다. `config.local.yaml`의 출처·참여 코드·인원수를 맞춘다. 제너레이터 루트에서 다음 순서로 확인한다.

```bash
qkok-session -c config.local.yaml
qkok-traffic live -c config.local.yaml
# 모델 처리 후 같은 회차에서 질문 묶음 대조
qkok-session -c config.local.yaml --questions
```

7. 기기 알림은 실제 참여자의 브라우저에서 권한·서비스 워커·구독 등록을 준비하고 질문 묶음 편입 후 답변을 시작한다. 구독이 없는 가상 참여자는 푸시 발송이 생략된다. 로그인 계정별로 브라우저 프로필을 분리한다. 내 알림 내역과 기기 수신은 따로 확인한다.

### load 전용 행사 준비

별도 부하 DB에서만 합성 호스트를 **최초 한 번** 등록하고 출력된 ID를 `demo.local.yaml`에 지정한다. 위 3단계에서 `qkok-seed demo`를 실행한 후 해당 회차만 LIVE로 준비한다. 이 절차는 호스트 로그인·행사 시작 API 시험을 포함하지 않는다.

```bash
docker exec -i qkok-demo-load-postgres-1 psql -X -U platform -d qkok_demo -c \
  "INSERT INTO users(provider,provider_subject,nickname) VALUES ('google','load-local-host','부하 시험') RETURNING id;"
# qkok-seed demo 실행 후, TAKE는 준비한 회차 이름
docker exec -i qkok-demo-load-postgres-1 psql -X -v ON_ERROR_STOP=1 -v take="$TAKE" -U platform -d qkok_demo <<'SQL'
UPDATE chat_rooms r SET status='LIVE', started_at=clock_timestamp()
FROM qkok_rehearsal.takes t JOIN users u ON u.provider_subject='load-local-host'
WHERE r.id=t.room_id AND t.name=:'take' AND r.host_id=u.id AND r.status='SCHEDULED';
SELECT r.join_code FROM chat_rooms r JOIN qkok_rehearsal.takes t ON t.room_id=r.id WHERE t.name=:'take';
SQL
```

[부하 시험 절차](https://github.com/ssafy16-team12/qkok-traffic-generator/blob/main/docs/load/README.md)에 따라 발급 인원과 단계별 목표를 맞춘다. 기본 1단계는 100명이 필요하다. 부하 모드의 채팅 성공은 저장·AI·당첨·브라우저 표시 검증과 별개다.

### 종료와 재촬영

`run` 터미널에서 Ctrl+C로 Java 프로세스를 종료한 뒤 큐콕 루트에서 `python infra/demo/demo.py "$MODE" down`을 실행한다. Caddy와 화면은 각 터미널에서 종료한다. 볼륨은 보존된다. 모드를 전환할 때는 먼저 기존 모드를 종료하고 `MODE`·`DEMO`·`PG_CONTAINER`를 함께 변경한다. 재촬영은 새 회차와 새 참여 코드를 사용한다.

오류가 나면 `$DEMO`의 역할별 로그와 `migrate.log`를 확인한다. 로그는 다음 실행 때 교체된다. 인증 실패는 발급기 표식·만료·출처, AI 대기는 GMS 설정·프록시·CA, 쿠폰 실패는 비공개 버킷과 전용 계정을 먼저 확인한다. `check`와 기동 성공만으로 외부 서비스 인증이나 알림 도착을 보장하지 않는다.

## 검증 기록

`python3 -B -m unittest discover -s infra/demo`로 설정·격리·중단 처리를 검증한다. 외부 연결 없이 실행된다.

큐콕 `cf5a7c3`의 백엔드와 [제너레이터 3e7c931](https://github.com/ssafy16-team12/qkok-traffic-generator/tree/3e7c931)에서 임시 호스트·LIVE 행사, Caddy와 신뢰한 로컬 TLS 인증서, 실제 발급기·PostgreSQL·Redis를 사용했다.

- show와 load에서 각 12명 입장·구독, 채팅 12건 접수·DB 저장, 구독자 수신 144건. 누락·중복·역순 0건. load에서 후보 12건의 모델 시도는 0회였다. 모드 전환 후 각각의 데이터 보존과 실행 중 종료 명령 차단을 확인했다.
- show에서 MinIO에 시연 쿠폰 13장을 준비하고 VAPID 공개키를 조회했다. 최초에는 외부 프록시 설정 누락으로 GMS가 실패했다. 프록시와 CA를 적용한 새 행사에서 질문 3건이 실제 GMS 처리 후 모두 `GROUPED`가 됐지만, 같은 발표 자료를 묻는 q01·q02도 별도 묶음으로 남아 표본 대조에 실패했다. 촬영 전에 같은 회차의 실제 그룹 ID를 확인한다.
- 실제 Google 계정 로그인, 기기 Push 수신, 브라우저 화면, 대규모 동시 접속은 이 시험에 포함하지 않았다.
