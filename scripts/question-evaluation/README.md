# 질문 모델 오프라인 평가

OPS-05의 합성 표본과 점수 계산 도구입니다. 워커 평가는 Java 21과 PostgreSQL을 사용합니다. 예시 예측의 오프라인 점수 계산은 Node.js 24의 표준 모듈만 사용합니다.

## QA-122 워커 군집화 평가

Java 21과 vector 확장이 설치된 평가용 PostgreSQL을 준비한다. `DB_URL`, `DB_USERNAME`(기본 platform), `DB_PASSWORD`를 설정한다. 평가 계정은 스키마 생성 권한이 필요하다. 서비스 DB와 분리한다. 아래 명령은 `backend`에서 실행한다.

```bash
# 기본 모드는 로컬 HTTP 대역으로 실행 흐름만 점검
./gradlew collectGroupingVectors -PgroupingSet=final
./gradlew replayGrouping -PgroupingSet=final

# 합성 질문만 실제 GMS로 전송. GMS_KEY 필요, 두 모델의 크레딧 사용
./gradlew collectGroupingVectors -PgroupingSet=scores -PuseGms=true
# 같은 벡터로 규칙과 SQL을 재검증. API 호출과 키 사용 없음
./gradlew replayGrouping -PgroupingSet=scores -PuseGms=true
```

두 명령에 같은 표본과 모드를 지정한다. 수집 결과는 `backend/build/grouping/<표본>/<모드>` 아래에 모델별로 저장된다. 규칙 비교 중에는 다시 수집하거나 clean을 실행하지 않는다. 기존 파일이 덮어써지거나 사라진다. 실사용자 데이터나 키를 평가 파일에 넣지 않는다.

| groupingSet | 문장 수 | 용도 |
| --- | ---: | --- |
| scores | 252 | 기존 180문장과 추가 72문장을 서로 다른 행사에서 채점한다. 앞 100문장 두 행사 조건도 별도로 확인한다. 예전 TSV의 고정 후보와 점수는 무시한다. |
| check | 60 | 수령 대상·입구와 출구 등 규칙 보완 |
| edge | 60 | 다운로드 표현 등 오편입 점검 |
| final | 60 | 규칙 확정 뒤 별도 주제로 확인 |

한 정답 묶음은 연속 세 문장이다. 끝에 물음표를 하나 붙여 판별을 건너뛴 질문 조건을 맞춘다. 모델별로 최대 5문장씩 번갈아 요청하며 p95Ms는 검증까지 포함한 호출 시간이다. 모의 실행 수치를 품질·성능 근거로 사용하지 않는다.

재생은 모델별로 별도 임시 스키마를 만들고 트랜잭션을 롤백한다. 실제 `saveEmbedding`과 `placeReady`를 사용한다. 같은 행사에서 먼저 처리한 질문만 후보가 된다. 한 행사, 두 행사 교대 배치, 배치 유지 후 순서 섞기(시드 122)를 비교한다. 이 작업에는 Redis·채팅 저장·모델 대기 시간이 포함되지 않는다.

- `pairs`는 올바르게 합친 쌍 / 잘못 합친 쌍 / 놓친 쌍이다. 서로 다른 행사에 있는 문장은 제외한다.
- `joins`는 정답만 들어 있는 묶음에 편입한 건 / 모든 편입 건 / 같은 답의 앞선 질문이 존재하는 건이다. 이미 오염된 묶음에 합치면 정답으로 인정하지 않는다.
- 분모가 없으면 N/A다. 고정 후보 방식인 `GroupingReplay`는 과거 실험을 설명하는 보조 도구로만 사용한다. [측정 조건과 결과](../../docs/design/qa-122-question-clustering.md)

## 오프라인 점수 계산 실행

저장소 루트에서 실행합니다.

```sh
node scripts/question-evaluation/evaluate.mjs scripts/question-evaluation/dataset.json scripts/question-evaluation/example-predictions.json
node --test scripts/question-evaluation/score.test.mjs
```

예시 예측에는 의도적으로 질문 누락과 잘못된 편입을 넣었습니다. 점수는 질문 재현율 `16/17`, 편입 정밀도 `4/5`, 편입 재현율 `4/6`이며 예시의 지연은 미측정입니다.

## 표본과 예측

- `dataset.json`의 `chats`는 채팅 ID, 본문, `isQuestion` 정답으로 구성합니다. `isQuestion`은 진행자에게 답변이나 안내를 요청하는 경우 `true`입니다. 참가자끼리의 대화와 인사·감탄·링크 단독 입력은 `false`입니다.
- `groupCases`는 이미 묶음이 있는 상황에서 새 질문의 편입을 판단하는 사례입니다. `chatId`는 평가할 질문, `candidateIds`는 후보 묶음을 식별하는 질문, `validAnchorIds`는 허용되는 편입 정답입니다. 빈 정답 목록은 새 묶음이 정답이라는 뜻입니다. `closedCandidateIds`는 답변을 마친 묶음을 나타냅니다.
- 예측 파일의 `questions`에는 채팅 ID와 `isQuestion`, `placements`에는 사례 ID와 `attachTo`를 기록합니다. `attachTo`는 후보 ID 또는 새 묶음을 뜻하는 `null`입니다. 각 예측에 측정한 `latencyMs`를 선택적으로 추가할 수 있습니다. ID는 순서와 관계없이 표본마다 한 번만 나와야 합니다.

## 점수 해석

- **질문 재현율**은 실제 질문 중 찾아낸 비율입니다. 질문 정밀도는 질문으로 분류한 항목 중 실제 질문의 비율입니다.
- **편입 정밀도**는 기존 묶음에 편입하겠다고 한 건 중 맞춘 비율입니다. **편입 재현율**은 편입이 정답인 사례 중 맞춘 비율입니다. 편입 재현율을 함께 보면 모든 질문을 새 묶음으로 보내서 편입을 피하는 경우를 확인할 수 있습니다.
- 비율은 `0`부터 `1` 사이 값입니다. 분모가 0인 지표와 지연을 기록하지 않은 단계의 p95는 `null`입니다. 지연은 기록된 표본 수와 함께 보고하며, p95는 오름차순 기준 `ceil(표본 수 × 0.95)`번째 값입니다.

모델 비교 시에는 후보 모델과 기준값에 같은 표본·전처리를 적용하고, 예측과 지연 기록을 이 도구에 넣습니다. 합성 표본은 계산과 평가 절차의 재현을 위한 예시이며, 실제 모델 성능 목표 달성 여부는 후속 평가에서 확인합니다.
