# 질문 모델 오프라인 평가

OPS-05의 합성 표본과 점수 계산 도구입니다. Node.js 24의 표준 모듈만 사용합니다.

## 실행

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

## 서비스 모델로 비교하기

Java 21과 Node.js 24를 사용한다. 저장소 루트에서 다음 두 명령을 차례로 실행한다.

```sh
(cd backend && ./gradlew evaluateQuestions)
node scripts/question-evaluation/compare.mjs
```

기본 실행은 로컬 시험 서버만 호출한다. 출력의 `mode`가 `simulation`이면 마스킹·요청 분할·응답 검증·채점 경로를 확인하는 용도다. 모의 점수로 모델 품질을 평가하거나 운영 기준값을 바꾸지 않는다.

실제 평가 시에는 실행 환경에 `GMS_KEY`를 비밀로 주입한 뒤 아래 명령을 사용한다. 키를 명령줄이나 저장소에 적지 않는다. 이 실행은 GMS 크레딧을 소모한다. 저장소의 합성 표본만 사용하며 실제 채팅·개인정보를 표본에 추가하지 않는다.

```sh
(cd backend && ./gradlew evaluateQuestions -PuseGms=true) && node scripts/question-evaluation/compare.mjs
```

- `mode=gms`와 모델 이름을 확인한다. 판별에는 서비스의 규칙을 먼저 적용하고 애매한 채팅만 GPT-4o mini로 보낸다. 군집 평가는 판별 오차와 분리하기 위해 정답 표본의 후보와 새 질문을 text-embedding-3-small로 처리한다. 요청은 최대 5건씩 나누며 같은 단계의 같은 채팅 ID는 한 번만 사용한다.
- `memberIds`는 대표 질문 ID별로 함께 묶인 질문 ID 목록이다. 답변 완료 후보는 제외한다. 묶음 내 최고 유사도, 대표 질문 유사도, 차순위와의 차이를 서비스와 같은 조건으로 비교한다. 첫 조합은 운영값 0.80·0.70·0.03이며 이후 조합은 한 항목씩 조정한다. 모델 결과는 모든 조합에서 재사용한다.
- `backend/build/question-evaluation/results.json`에는 호출별 시간·건수와 예측을 기록한다. 정답과 비교할 때는 같은 버전의 표본을 사용한다. 편입 정밀도와 함께 편입 재현율, 실제 편입 건수도 확인한다. 표본이 작아 한 번의 결과로 운영 기준값을 확정하지 않는다.
- `timings`의 p95는 단계별 모델 요청 시간이다. 개별 채팅의 지연은 측정하지 않아 채점 결과에 `null`로 남는다. 5초 목표는 별도 부하 시험에서 채팅 접수부터 저장·대기·재시도·묶음 반영까지 측정한다.
