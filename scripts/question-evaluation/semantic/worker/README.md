# QA-125 실제 워커 지연 측정

[QA-125 시험용 워커](../../../../docs/troubleshooting/question-clustering.md#qa-125-모델-비교와-병렬-재판정) · [QA-127 운영 코드 실측](../../../../docs/troubleshooting/question-clustering.md#qa-127-운영-코드-검증)

이 디렉터리는 합성 부하 시험 전용이다. 두 PR의 코드를 임시 디렉터리에 조립하고, 별도 Docker 컨테이너에 빈 PostgreSQL과 Redis를 띄운다. 기존 애플리케이션이나 배포 설정에 적용하지 않는다. 시험에 쓰는 프로세스에는 GMS_KEY가 필요하고 실제 GMS 크레딧이 차감된다. 생성한 DB에는 운영 데이터를 넣지 않는다.

## 준비

JDK 21, Python 3.12, Git, Docker, tar와 Gradle 의존성을 받을 수 있는 환경이 필요하다. 저장소 루트에서 실행한다. GMS_KEY는 워커 실행 환경의 비밀 변수로 미리 설정한다. 기존 결과 경로는 덮어쓰지 않는다.

```sh
git fetch origin refs/pull/114/head refs/pull/123/head refs/pull/124/head
cd scripts/question-evaluation/semantic/worker
python3.12 -m venv /tmp/qkok-worker-venv
. /tmp/qkok-worker-venv/bin/activate
python -m pip install redis==5.2.1
python -m unittest -v
lab=$(mktemp -d)
python prepare.py "$lab/source"
(cd "$lab/source/backend" && ./gradlew workerClasspath)
python start.py "$lab/source" "$lab/results" &
worker=$!
until test -f "$lab/results/containers"; do
    kill -0 "$worker" || break
    sleep 1
done
```

`prepare.py`는 고정된 PR 커밋을 사용한다. 저장소가 얕은 복제본이면 해당 커밋의 이력도 가져와야 한다. 워커가 준비되면 Ready가 출력된다. 시작이 실패하면 임시 경로의 worker.log를 확인한다.

## 실행과 종료

```sh
out="$lab/results"
python load.py "$out" smoke smoke
python load.py "$out" normal normal1
for n in 1 2 3
do
    sleep 2
    python load.py "$out" burst "burst$n"
done
sleep 2
python load.py "$out" burst rules --rules-only
for n in 4 5
do
    sleep 2
    python load.py "$out" burst "burst$n"
done
python summarize.py "$out"
touch "$out/stop"
wait "$worker"
```

실행 중단 시에도 stop 파일을 만들어 종료한다. start.py는 자신이 시작한 컨테이너만 정리한다. 각 실행은 새 방을 두 개 생성하며 다른 시험과 동시에 실행하지 않는다. `--rules-only`는 질문 여부를 전부 물음표 규칙으로 확정한다. 임베딩과 의미 재판정은 여전히 실제 GMS를 사용한다.

## 확인할 항목

- 시험별 JSON은 접수 순서에서 복원한 입력 번호, 단계별 누적 시간(초), 최종 묶음과 GMS 작업 통계를 저장한다. 질문 원문과 키를 저장하지 않는다.
- counts는 저장 건수와 중복을 제외한 방·순번 수다. pending은 두 방의 classifier 소비자 그룹에서 처리 확인을 기다리는 수다. 입력 건수와 단계별 누락을 함께 검사한다.
- p95는 목표 판정용으로 미반영 건을 무한대로 센다. observed_p95는 각 단계에 도달한 질문만 집계한다. joins는 정답 편입 수, 실제 편입 수, 가능한 편입 수다.
- worker.log에서 QA_REVIEW_ERROR, QA_PLACEMENT_ERROR 및 HTTP 상태를 확인한다. QA_NO_VERDICT는 임시 배정 때 없던 후보가 생겼거나 유효한 판정이 없는 경우다. QA_REPLAN은 반영 직전 대기열 변경으로 재계획한 경우다.
- 기본 시험은 컨테이너를 한 번 띄우고 예열 후 수행한다. CPU, GMS 응답 시간과 질문 비율에 따라 결과가 달라진다.

## QA-127 운영 코드 시험

같은 Python 환경에서 저장소 루트로 이동한다. 이 명령은 기존 QA-125 시험 소스를 조립하는 과정을 건너뛰고 현재 브랜치의 실행 JAR, Flyway 마이그레이션과 접수 Lua를 사용한다. 합성 문장은 원래 비교에 쓴 커밋 `04e15ef`의 표본으로 고정한다. GMS_KEY가 필요하며 실제 크레딧이 차감된다. 격리된 DB와 Redis만 사용한다.

```sh
set -eu
(cd backend && ./gradlew bootJar)
lab=$(mktemp -d)
out="$lab/results"
d=scripts/question-evaluation/semantic/worker
python "$d/start.py" "$PWD" "$out" --runtime &
worker=$!
trap 'if test -d "$out"; then touch "$out/stop"; fi; wait "$worker"' EXIT
until test -s "$out/containers"; do
    kill -0 "$worker" || exit 1
    sleep 1
done
python "$d/load.py" "$out" smoke smoke
python "$d/load.py" "$out" normal normal1
for i in 1 2 3 4 5; do python "$d/load.py" "$out" burst "burst$i"; done
python "$d/summarize.py" "$out"
```

JSON의 `runtime=true`로 시험용 워커와 구분한다. 운영 코드는 시험용 호출 로그를 남기지 않으므로 빈 `calls` 값을 호출 0회로 해석하지 않는다. 시간은 Redis 접수부터 PostgreSQL 최초 그룹 지정 커밋까지다. 정답 편입 수, 실제 편입 수, 가능한 편입 수가 차례로 `joins`에 들어간다.
