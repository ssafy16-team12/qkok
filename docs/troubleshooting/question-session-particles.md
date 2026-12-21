# ‘2부는’과 ‘2부 시작’이 다른 질문으로 저장된 이유 (QA-165)

## 같은 시작 시간이라도 답이 달라지는 경우

프런트 통합 시험에서 “2부는 몇 시에 시작해요?”와 “다음 발표 시작 시간이 언제인가요?”가 따로 표시됐다. 두 문장의 유사도는 0.4785였다. 1부에 발표가 두 개라면 다음 발표는 1부 안에 있을 수도 있다. 행사 진행 순서를 모르는 상태에서 두 질문을 묶으면 사회자가 다음 발표 시각을 답했을 때 2부 질문까지 답변 완료로 처리할 수 있다. 이 쌍은 계속 구분해야 한다.

두 번째 질문만 “2부 시작 시간이 언제인가요?”로 바꿔 대상을 고정했다. 이때도 두 질문이 따로 표시됐다. 실제 GMS로 다시 얻은 유사도는 **0.9256**이었다. 두 질문 모두 DB에서 `GROUPED`였지만 `group_id`가 달랐다. `GROUPED`는 새 묶음을 생성해도 기록되므로 묶음 ID를 비교했다.

## 점수가 높아도 합쳐지지 않은 경로

기존 비교 규칙은 ‘2부 시작’과 ‘2세션 시작’을 같은 순서로 읽었다. ‘2부스’나 ‘2부문’까지 같은 세션으로 읽으면 안 되므로 ‘부’ 다음에 오는 표현을 제한했다. 공백을 없앤 ‘2부시작’은 이 조건을 통과하지만 ‘2부는몇시에’에서는 ‘는’이 시간 표현을 가렸다.

| 원문 | 변경 전 추출한 조건 | 변경 후 추출한 조건 |
| --- | --- | --- |
| 2부는 몇 시에 시작해요? | 2 | 2세션 |
| 2부 시작 시간이 언제인가요? | 2세션 | 2세션 |
| 다음 발표 시작 시간이 언제인가요? | 다음 | 다음 |

[자동 편입](../../backend/src/main/java/com/team12/platform/question/classifier/QuestionGroupMatcher.java)은 조건이 다르면 점수 기준을 적용하기 전에 후보를 건너뛴다. [AI 재판정 후보 검사](../../backend/src/main/java/com/team12/platform/question/classifier/QuestionRejection.java)에서도 회차 조건이 충돌하면 제외한다. 따라서 점수를 낮추거나 재판정 모델을 바꿔도 이 쌍은 같은 묶음에 들어갈 수 없었다.

## 변경 범위와 선택 이유

[QuestionExpression](../../backend/src/main/java/com/team12/platform/question/classifier/QuestionExpression.java)에서 번호 다음의 ‘부’와 시간 표현 사이에 조사 하나가 있어도 회차로 인식하도록 했다. ‘는·가·의·도·만·에·에서’ 뒤에 ‘언제·시작·종료·몇 시’가 바로 이어질 때 적용한다. 문장 전체에서 조사를 지우지 않아 ‘2부스’, ‘2부문’과 같은 단어를 보존한다. ‘2부는 곧 시작하나요?’처럼 중간에 다른 말이 들어가면 이번 규칙만으로는 회차를 확정하지 않는다.

기존 자동 편입과 재판정이 같은 비교 코드를 사용하므로 양쪽을 함께 바로잡을 수 있다. 채팅 원문과 대표 질문, 임베딩 입력 및 모델은 유지했다. 최근접·대표 유사도 기준 0.80·0.70, 0.60·0.55, 0.45·0.45와 최소 격차 0.03도 그대로다. 기존에 분리된 묶음은 소급해서 합치지 않는다.

## 실제 GMS와 PostgreSQL 비교

[수정 전 코드](https://github.com/ssafy16-team12/qkok/tree/e60fd4d572e9bce5d70e43051b69859a99fa3e7b)와 수정 후 코드에서 같은 문장을 순서대로 사용했다. 매번 새 LIVE 행사에 한 참여자의 채팅 두 건을 저장하고 후보로 등록했다. `classifier` 프로필에서 실제 GMS의 `text-embedding-3-large`를 1,536차원으로 사용했다. 행사별로 `processRoom`을 한 번 실행하고 두 행의 `group_id`와 pgvector의 코사인 유사도를 조회했다. 전후에 임베딩을 각각 새로 구했으므로 점수는 조금 달라질 수 있다.

- A는 “2부는 몇 시에 시작해요?”다.
- B는 “2부 시작 시간이 언제인가요?”다.

| 입력 순서 | 유사도 전 → 후 | 묶음 ID 전 → 후 | 기대 결과 |
| --- | ---: | --- | --- |
| A → B | 0.9256 → 0.9255 | (1, 2) → (1, 1) | 병합 |
| B → A | 0.9255 → 0.9255 | (3, 4) → (2, 2) | 병합 |
| 2부가 언제 시작하나요? → B | 0.8893 → 0.8893 | (5, 6) → (3, 3) | 병합 |
| 2부의 시작 시각이 궁금해요? → B | 0.8412 → 0.8412 | (7, 8) → (4, 4) | 병합 |
| A → 다음 발표 시작 시간이 언제인가요? | 0.4783 → 0.4783 | (9, 10) → (5, 6) | 분리 |
| A → 3부 시작 시간이 언제인가요? | 0.7653 → 0.7652 | (11, 12) → (7, 8) | 분리 |
| A → 2부 종료 시간이 언제인가요? | 0.7717 → 0.7730 | (13, 14) → (9, 10) | 분리 |
| 오늘 2부는 몇 시에 시작해요? → 내일 2부 시작 시간이 언제인가요? | 0.6548 → 0.6548 | (15, 16) → (11, 12) | 분리 |

묶여야 하는 네 쌍은 **0/4 → 4/4**, 분리해야 하는 네 쌍은 **4/4 → 4/4**로 판정이 맞았다. A와 B의 순서를 바꾼 경우를 포함한 소수의 회귀 사례다. 이 결과만으로 전체 질문의 정밀도·재현율을 추정할 수 없다. WebSocket과 Redis 소비자, 워커 대기 시간도 측정하지 않았다.

## 재검증

실제 GMS 확인 시에는 표의 각 행을 새 행사에서 한 번씩 실행한다. 같은 행사의 앞선 질문이 후보로 남으면 결과를 비교하기 어렵다. 아래 쿼리에서 두 묶음 ID가 같은지 확인한다. `:first`와 `:second`에는 해당 행사의 두 채팅 ID를 넣는다.

```sql
SELECT a.stage, b.stage, a.group_id, b.group_id,
       1 - (a.embedding <=> b.embedding) AS similarity
FROM questions a
JOIN questions b ON b.chat_room_id = a.chat_room_id
WHERE a.chat_message_id = :first AND b.chat_message_id = :second;
```

자동 테스트에서는 외부 비용 없이 조건 판정을 재현한다. [자동 편입](../../backend/src/test/java/com/team12/platform/question/classifier/QuestionGroupMatcherTest.java)은 기존 점수 경계를 확인하고 [재판정 후보](../../backend/src/test/java/com/team12/platform/question/classifier/QuestionRejectionTest.java)는 양방향을 검사한다. [통합 테스트](../../backend/src/test/java/com/team12/platform/question/classifier/GmsQuestionClassificationIntegrationTest.java)는 모든 질문에 같은 모의 벡터를 줘도 다른 회차와 종료 질문을 분리하는지 확인한다. [로컬 인프라](../../infra/README.md)를 준비한 뒤 backend에서 실행한다.

```bash
TEAM12_RUN_INFRA_TESTS=true ./gradlew test \
  --tests '*QuestionGroupMatcherTest' --tests '*QuestionRejectionTest' \
  --tests '*GmsQuestionClassificationIntegrationTest'
```
