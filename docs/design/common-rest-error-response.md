# REST 공통 오류 응답 설계

REST API는 요청 실패를 HTTP 상태와 JSON `{code, message}`로 전달합니다. 프런트엔드는 분기가 필요할 때 `code`를 사용하고, 사용자에게 안내할 때 `message`를 사용합니다. 공개 응답의 기본 계약은 SPEC 8.1을 따릅니다. [상세 SPEC 8.1](../requirements/SPEC.md#81-공통-규약-추천)

## 담당 범위

| 담당 | 역할 |
| --- | --- |
| COMMON | REST 응답 객체와 API 프로필의 공통 예외 처리기를 제공합니다. 입력을 읽거나 검증하는 과정의 오류와 예상 밖 서버 오류를 공통 형식으로 변환합니다. |
| A · 채팅·알림 | WebSocket의 연결·구독·채팅 접수 오류에는 SPEC 8.3의 채팅 계약을 적용합니다. 알림 조회 등 REST API는 공통 오류 응답을 사용합니다. |
| B · 인증·행사·질문 | 인증과 행사 역할·상태를 판단합니다. Spring Security 필터에서 발생하는 인증·인가 오류는 보안 진입점에서 같은 응답 형식을 사용하도록 연결합니다. |
| C · 경품·쿠폰·현황판 | 재고 부족, 중복 쿠폰, 추첨 대기 같은 실패 조건과 해당 응답 코드·헤더를 도메인 계약에서 정합니다. |

[파트 분담](../conventions/team-responsibilities.md) · [백엔드 개발 가이드](../conventions/backend-development-guide.md#의존성-트랜잭션과-예외)

## 첫 구현 범위

| 상황 | HTTP | 응답 코드 | 응답 메시지 |
| --- | --- | --- | --- |
| 요청 본문 또는 요청 값이 형식·길이·필수 조건을 위반 | 400 | `VALIDATION_FAILED` | 요청 DTO나 컨트롤러에 정의된 필드 이름을 확인할 수 있으면 포함합니다. 예를 들어 `title 필드를 확인해 주세요.`로 안내합니다. |
| JSON 문법이 잘못되어 본문을 읽을 수 없음 | 400 | `VALIDATION_FAILED` | `요청 형식을 확인해 주세요.`로 안내합니다. |
| REST 컨트롤러에서 발생한 예상 밖 예외 | 500 | `INTERNAL_SERVER_ERROR` | `요청 처리 중 오류가 발생했습니다.`로 안내합니다. 응답에는 내부 오류 원문·스택·입력값을 담지 않습니다. |

`401 UNAUTHENTICATED`, `403 FORBIDDEN`·`NOT_JOINED`, `404 NOT_FOUND`, `409 INVALID_STATE` 등은 SPEC에 적힌 의미에 따라 각 인증·도메인 기능에서 연결합니다. WebSocket·Worker 오류, 프록시가 자체 생성하는 응답, 컨트롤러로 연결되지 않는 주소의 오류는 해당 진입점에서 관리합니다.

### 400 입력 오류 매핑

Spring MVC가 정한 상태가 400이면 공통 처리기는 아래 예외를 `VALIDATION_FAILED`로 변환합니다.

| 예외 | 발생 조건 |
| --- | --- |
| `HttpMessageNotReadableException` | 요청 본문을 읽거나 객체로 변환할 수 없습니다. |
| `MethodArgumentNotValidException` | `@Valid`로 검사한 요청 객체가 입력 제약을 위반합니다. |
| `HandlerMethodValidationException` | 컨트롤러의 입력 인수가 `@Min` 같은 메서드 제약을 위반합니다. |
| `MissingServletRequestParameterException` | 필수 요청 파라미터가 빠졌습니다. |
| `MissingServletRequestPartException` | 필수 멀티파트 항목이 빠졌습니다. |
| `MissingRequestHeaderException` | 필수 요청 헤더가 빠졌습니다. |
| `MissingRequestCookieException` | 컨트롤러가 필수로 선언한 요청 쿠키가 빠졌습니다. |
| `MethodArgumentTypeMismatchException` | 요청값을 컨트롤러가 요구한 타입으로 변환할 수 없습니다. |

`HandlerMethodValidationException`이 컨트롤러 **반환값** 검증에서 발생하면 Spring MVC가 상태를 500으로 정하고, 공통 처리기는 `INTERNAL_SERVER_ERROR`를 반환합니다. 표에 없는 400 예외에는 Spring MVC 또는 기능에서 정한 응답을 적용합니다. [공통 예외 처리기](../../backend/src/main/java/com/team12/platform/common/exception/ApiExceptionHandler.java)

## 코드 구성

1. `common.exception.ApiErrorResponse`를 `record ApiErrorResponse(String code, String message)`로 정의합니다. HTTP 상태는 실제 응답 상태에 표시합니다.
2. `common.exception.ApiExceptionHandler`에 `@RestControllerAdvice`와 `@Profile("api")`를 적용합니다. Spring MVC의 `ResponseEntityExceptionHandler`를 재사용하고, 요청 본문 파싱 실패, 요청 값 누락·타입 변환 실패, 입력 검증 실패의 변환 지점을 구현합니다. 입력 검증과 컨트롤러 반환값 검증을 구분해 서버의 반환값 문제는 500으로 처리합니다.
3. 예상 밖 예외는 공통 500 응답으로 처리합니다. Spring MVC가 의미와 상태를 이미 정한 실패와 도메인이 정의한 응답을 우선 처리합니다. 도메인 전용 Advice가 있으면 공통 처리기보다 먼저 적용합니다. `Allow`나 `Retry-After`처럼 기존 응답 헤더에 담긴 의미를 보존합니다.
4. 오류 메시지는 서버가 정한 문구와 신뢰할 수 있는 필드 이름으로 구성합니다. 외부 입력값, JWT, 쿠폰 코드, 예외 원문과 내부 스택은 응답이나 공통 오류 로그에서 제외합니다.

`@Valid`의 DTO 길이·필수 조건 검증에는 Spring Boot의 Validation 스타터를 사용합니다. 버전은 기존 Boot BOM으로 관리합니다. 도메인 전용 예외 매핑은 해당 기능의 HTTP 계층에 둡니다. [백엔드 의존성](../../backend/build.gradle)

## 완료 조건과 테스트

| 검증 | 기대 결과 |
| --- | --- |
| 올바른 요청 | 기존 정상 응답의 상태와 본문이 유지됩니다. |
| 잘못된 JSON·누락된 값·타입이 다른 값·Bean Validation 실패 | HTTP 400과 `{code, message}`를 반환합니다. 안전하게 식별한 입력 필드 이름이 메시지에 표시됩니다. |
| 예상 밖 예외·반환값 검증 실패 | HTTP 500과 일반화된 메시지를 반환합니다. 응답에서 내부 예외 메시지와 원래 입력값의 노출이 없어야 합니다. |
| 기존 HTTP 오류 의미 | 지원하지 않는 메서드는 405와 `Allow` 헤더를 유지합니다. 이미 정한 오류가 범용 500으로 바뀌지 않는지 확인합니다. |
| 프로필 격리 | API에만 공통 REST 예외 처리기가 등록됩니다. Chat·Worker 단독 실행에는 등록되지 않습니다. |

테스트용 컨트롤러에서 MockMvc로 실제 HTTP 상태·JSON·헤더를 검증하고, 기존 역할별 테스트와 백엔드 빌드를 실행합니다. [검증 가이드](../conventions/backend-development-guide.md#테스트와-코드-스타일)
