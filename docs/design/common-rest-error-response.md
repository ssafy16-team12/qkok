# REST 공통 오류 응답 설계

REST API는 요청 실패를 HTTP 상태와 JSON `{code, message}`로 전달합니다. 프런트엔드는 분기가 필요할 때 `code`를 사용하고, 사용자에게 안내할 때 `message`를 사용합니다. 공개 응답의 기본 계약은 SPEC 8.1을 따릅니다. [상세 SPEC 8.1](../requirements/SPEC.md#81-공통-규약-추천)

## 담당 범위

| 담당 | 역할 |
| --- | --- |
| COMMON | REST 응답 객체, 공통 예외 타입과 API 프로필의 공통 예외 처리기를 제공합니다. 입력 검증, 경로·요청 방식·데이터 형식 오류, 기능에서 지정한 오류와 예상 밖 서버 오류를 공통 형식으로 변환합니다. |
| A · 채팅·알림 | WebSocket의 연결·구독·채팅 접수 오류에는 SPEC 8.3의 채팅 계약을 적용합니다. 알림 조회 등 REST API는 공통 오류 응답을 사용합니다. |
| B · 인증·행사·질문 | 인증과 행사 역할·상태를 판단합니다. Spring Security 필터에서 발생하는 인증·인가 오류는 보안 진입점에서 같은 응답 형식을 사용하도록 연결합니다. |
| C · 경품·쿠폰·현황판 | 재고 부족, 중복 쿠폰, 추첨 대기 같은 실패 조건과 해당 응답 코드·헤더를 도메인 계약에서 정합니다. |

[파트 분담](../conventions/team-responsibilities.md) · [백엔드 개발 가이드](../conventions/backend-development-guide.md#의존성-트랜잭션과-예외)

## 큐콕 REST 오류 코드

| HTTP | 응답 코드 | 언제 반환하는지 | 적용 위치 |
| --- | --- | --- | --- |
| 400 | `BAD_REQUEST` | 구체적인 입력 검증 코드가 지정되지 않은 잘못된 요청 | 공통 REST 오류 처리기 |
| 400 | `VALIDATION_FAILED` | 요청 형식·필수값·길이 등 입력 조건을 위반한 경우 | 공통 REST 오류 처리기 |
| 401 | `UNAUTHENTICATED` | 로그인이 필요한 요청에서 사용자를 인증할 수 없는 경우 | 인증 진입점 |
| 403 | `FORBIDDEN` | 인증된 사용자의 역할로 해당 동작을 할 수 없는 경우 | 각 기능의 권한 검사 |
| 403 | `NOT_JOINED` | 행사에 입장해야 하는 요청에서 입장 기록이 없는 경우 | 행사 입장 권한 검사 |
| 404 | `NOT_FOUND` | 요청 경로가 없거나, 대상이 없거나, 권한에 따라 대상의 존재를 숨겨야 하는 경우 | 공통 REST 오류 처리기와 각 기능의 조회·권한 검사 |
| 405 | `METHOD_NOT_ALLOWED` | 경로에서 지원하지 않는 요청 방식을 사용한 경우 | 공통 REST 오류 처리기 |
| 409 | `INVALID_STATE` | 현재 상태에서 해당 동작을 수행할 수 없는 경우 | 각 기능의 상태 검사 |
| 409 | `ACTIVE_FIRST_COME_EXISTS` | 방에 진행 중인 선착순이 이미 있는 경우 | 선착순 경품 기능 |
| 409 | `DUPLICATE_COUPON` | 같은 입력 코드가 이미 등록된 경우 | 쿠폰 등록 기능 |
| 413 | `FILE_TOO_LARGE` | 쿠폰 이미지가 허용 크기를 초과하는 경우 | 쿠폰 업로드 |
| 415 | `UNSUPPORTED_MEDIA_TYPE` | 경로에서 지원하지 않는 요청 데이터 형식을 사용한 경우 | 공통 REST 오류 처리기 |
| 429 | `RATE_LIMITED` | REST 요청이 적용 중인 요청 한도를 넘은 경우 | 요청 제한을 적용하는 경로 |
| 500 | `INTERNAL_SERVER_ERROR` | REST 요청 처리 중 예상 밖 서버 오류가 발생한 경우 | 공통 REST 오류 처리기 |
| 503 | `DRAW_NOT_READY` | 랜덤 마감 뒤 채팅 저장이 끝나기 전에 추첨을 요청한 경우. `Retry-After`를 함께 전달합니다. | 추후 구현인 호스트 수동 추첨 API `PRIZE-13` |
| 기존 오류 상태 | `HTTP_ERROR` | 공통 또는 기능별 응답 코드가 지정되지 않은 오류 | 공통 REST 오류 처리기 |

기능별 응답 코드는 해당 기능이 실패 조건을 판단해 `ApiException`의 HTTP 상태, 오류 코드 및 공개 안내 문구를 지정합니다. [상세 SPEC 8.1](../requirements/SPEC.md#81-공통-규약-추천) · [REST 엔드포인트](../requirements/SPEC.md#82-rest-엔드포인트-api-컨테이너)

- `VALIDATION_FAILED`는 확인할 수 있는 입력 필드 이름을 메시지에 포함합니다. 예를 들어 `title 필드를 확인해 주세요.`로 안내합니다. 안전하게 특정할 필드가 없으면 `요청 형식을 확인해 주세요.`로 안내합니다.
- `INTERNAL_SERVER_ERROR`는 `요청 처리 중 오류가 발생했습니다.`로 안내합니다. 응답에는 내부 오류 원문·스택·입력값을 담지 않습니다.

## 코드 구성

1. `common.exception.ApiErrorResponse`를 `record ApiErrorResponse(String code, String message)`로 정의합니다. HTTP 상태는 실제 응답 상태에 표시합니다.
2. `common.exception.ApiException`에 기능이 정한 HTTP 상태·코드·공개 안내 문구를 담습니다. 공통 처리기가 이 예외를 변환하므로 기능별 Advice 없이 동일한 응답 형식을 쓸 수 있습니다.
3. `common.exception.ApiExceptionHandler`의 `@RestControllerAdvice`를 `@Profile("api")`에서 적용합니다. 컨트롤러가 선택되기 전에 발생한 MVC 오류도 변환합니다. 실패의 HTTP 상태와 `Allow`, `Retry-After` 같은 응답 헤더를 보존합니다.
4. 예상 밖 예외는 공통 500 응답으로 처리합니다. 오류 응답에는 서버가 정한 안내 문구와 필요한 입력 필드 이름만 담습니다. 공통 500 로그에는 실제 입력값 대신 등록된 요청 경로 패턴과 예외의 첫 코드 위치만 남깁니다.

`@Valid`의 DTO 길이·필수 조건 검증에는 Spring Boot의 Validation 스타터를 사용합니다. 버전은 기존 Boot BOM으로 관리합니다. [백엔드 의존성](../../backend/build.gradle)

## 완료 조건과 테스트

| 검증 | 기대 결과 |
| --- | --- |
| 올바른 요청 | 기존 정상 응답의 상태와 본문이 유지됩니다. |
| 잘못된 JSON·누락된 값·타입이 다른 값·Bean Validation 실패 | HTTP 400과 `{code, message}`를 반환합니다. 안전하게 식별한 입력 필드 이름이 메시지에 표시됩니다. |
| 예상 밖 예외·반환값 검증 실패 | HTTP 500과 일반화된 메시지를 반환합니다. 로그에는 등록된 경로 패턴과 코드 위치만 기록합니다. |
| 경로·요청 방식·데이터 형식 오류 | 404, 405, 415에서 `{code, message}`와 기존 상태·헤더를 반환합니다. |
| 업무 오류 및 기존 HTTP 오류 | 공통 예외에 지정한 상태·코드·문구를 반환합니다. 프레임워크 오류는 공개 문구를 사용하고 기존 상태와 응답 헤더를 보존합니다. |
| 프로필 격리 | API에만 공통 REST 예외 처리기가 등록됩니다. Chat·Worker 단독 실행에는 등록되지 않습니다. |

테스트용 컨트롤러에서 MockMvc로 실제 HTTP 상태·JSON·헤더를 검증하고, 기존 역할별 테스트와 백엔드 빌드를 실행합니다. [검증 가이드](../conventions/backend-development-guide.md#테스트와-코드-스타일)
