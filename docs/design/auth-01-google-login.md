# 큐콕 Google 로그인과 로그인 상태 복원

AUTH-01은 Google 로그인과 서비스 JWT 발급을, 포함 요구사항인 AUTH-02는 `GET /api/me`를 통한 로그인 상태 복원을 담당합니다. [기능명세서](../requirements/기능명세서.md#1-계정인증) · [JWT 공통 검증 설계](auth-04-jwt-validation.md)

## 로그인 흐름

1. 브라우저가 `GET /oauth2/authorization/google`에서 로그인을 시작합니다. 콜백은 `/login/oauth2/code/google`로 돌아옵니다. Spring Security가 임시 HTTP 세션에 넣은 `state`와 OpenID Connect 인증 응답을 검증합니다.
2. API는 `google`과 Google 계정 식별자(`sub`)로 사용자를 조회하거나 생성합니다. Flyway V2의 `(provider, provider_subject)` 유일 제약으로 동시 로그인에서도 중복 행을 방지합니다. 처음 로그인할 때 Google 표시 이름을 사용합니다. 앞뒤 공백과 제어 문자를 정리한 뒤 50자까지 저장하며, 비어 있으면 `큐콕 사용자`를 사용합니다. 재로그인에는 저장된 닉네임을 사용합니다. [사용자 테이블](../../backend/src/main/resources/db/migration/V2__create_core_schema.sql)
3. API는 내부 사용자 번호로 `RS256` JWT를 발급하고 `__Host-qkok-access`에 담습니다. 쿠키는 호스트 전용이며 `HttpOnly`, `Secure`, `SameSite=Lax`, `Path=/`를 적용합니다. JWT와 쿠키의 기본 유효기간은 15분입니다. 성공 시 임시 세션을 종료하고 `/`로 돌아갑니다. Google 인증에 실패하면 `/?login=failed`로 돌아갑니다. Google 토큰은 콜백 안에서만 사용합니다.

## REST 인증

`GET /api/me`에 들어온 쿠키를 공통 검증기로 확인한 뒤 인증 주체의 내부 사용자 번호로 `users`를 조회합니다. 성공 응답은 `{id, nickname, provider}`입니다. 인증 정보가 유효하지 않거나 계정이 없으면 `401`과 `{code, message}`를 반환하며 오류 코드는 `UNAUTHENTICATED`입니다. 이 경로는 요청의 JWT로 상태를 복원합니다.

행사 생성 POST 요청은 AUTH-07에서 로그인 쿠키 인증과 CSRF 보호를 함께 적용합니다. 인증과 CSRF를 통과한 뒤 제목의 공백 제거 후 200자 제한과 `401`·`400`·`201` 응답을 확인합니다. WebSocket 진입점은 `CHAT-05·06`에서, 로그아웃 재시도와 채팅 종료는 [AUTH-03·06 계약](auth-04-jwt-validation.md#로그아웃과-탈취-대응)을 따릅니다.

## API 환경 설정

| 설정 | 값 |
| --- | --- |
| `qkok.auth.google.enabled` | 기본 비활성. `api` 프로필에서 `true`로 설정하면 Google 로그인과 `/api/me`를 활성화합니다. |
| `qkok.auth.google.client-id`, `qkok.auth.google.client-secret` | Google에 등록한 클라이언트 정보입니다. |
| `qkok.auth.google.callback-uri` | Google에 등록한 외부 절대 HTTPS 콜백 주소입니다. 경로는 `/login/oauth2/code/google`입니다. |
| `qkok.auth.jwt.enabled`, `issuer`, `audience`, `public-keys`, `max-lifetime` | `qkok.auth.jwt`의 기존 검증 설정입니다. 로그인과 함께 활성화합니다. |
| `qkok.auth.jwt.issuance.private-key`, `key-id` | API에서 읽는 RSA PKCS#8 PEM 개인키 리소스와 서명용 키 식별자입니다. 대응하는 공개키가 검증용 JWKS에 있어야 합니다. |
| `qkok.auth.jwt.issuance.lifetime` | 기본 `15m`. 검증기에 설정한 최대 수명 이내로 지정합니다. |

HTTPS 외부 주소와 콜백 등록은 배포 환경에 맞춥니다. Google 인증을 시작한 API 인스턴스가 콜백도 받도록 배포하거나 임시 세션 저장소를 공유합니다. Chat에는 공통 JWT 검증 설정과 공개키를 제공합니다. 프런트는 로그인 후 같은 출처에서 `/api/me`를 호출해 사용자 정보를 표시하고 `401`을 받으면 로그아웃 상태로 표시합니다.

## 검증

- 테스트용 Google 응답과 테스트 서명 키로 OAuth 시작, 콜백, 실제 쿠키 발급, 별도 REST 요청의 `/api/me` 응답을 검증합니다.
- 누락·불일치·재사용 `state`, 쿠키 없음·만료, 최초 로그인·재로그인, 동일 계정 동시 요청을 검증합니다.
- 실제 Google 계정으로 로그인하는 검증은 팀의 HTTPS 주소와 Google 등록 정보를 적용한 배포 환경에서 진행합니다.
