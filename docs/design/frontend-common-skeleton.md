# 프런트엔드 공통 뼈대

참여자 화면과 호스트 화면이 함께 쓰는 기반 코드다. 화면은 모바일 웹만 구현한다(2026-12-21 결정). 디자인 기준은 화면 시안 C안(연두 `#43E660`)이다.

## 문제 정의

두 담당자가 같은 서버 계약(로그인 쿠키, CSRF, STOMP)을 각자 구현하면 처리 방식이 갈라지고 병합 때 충돌한다. 발표(12/24)까지 남은 3일 안에 두 사람이 동시에 화면을 만들 수 있어야 한다.

## MECE 축과 결정

| 축 | 필요한 것 | 결정 | 뺀 대안 |
| --- | --- | --- | --- |
| 화면 이동 | 주소별 화면, 로그인 필요 화면 막기 | `vue-router` 4. 참여자는 최상위, 호스트는 `/host` 아래 | 직접 구현: 뒤로 가기와 새로고침 복원을 다시 만들어야 한다 |
| 서버 호출 | 쿠키 인증, CSRF 헤더, 공통 오류 형식 `{code, message}` | `fetch` 래퍼 `src/api/http.js`. 변경 요청에 `X-XSRF-TOKEN`, 403이면 토큰을 새로 받아 한 번 재시도, 401이면 로그인 화면 | axios: 기능 차이가 없고 의존성만 는다 |
| 로그인 상태 | `/api/me` 복원, 로그인 뒤 원래 화면 복귀, 로그아웃 503 재시도 | `src/stores/session.js`(Pinia). 돌아갈 주소 저장 등 도움 함수는 `src/auth/session.js`. 서버가 로그인 뒤 항상 `/`로 보내므로 돌아갈 주소를 `sessionStorage`에 저장 | Vue `reactive` 모듈: 처음에는 이 방식이었으나 공유 데이터가 늘어 [ADR 0008](../adr/0008-pinia-state.md)로 Pinia에 옮겼다 |
| 도메인 데이터 | 여러 화면이 같이 쓰는 행사·경품·질문·당첨·알림 | `src/stores/`의 Pinia store. store는 데이터와 API 호출, 컴포넌트는 입력·진행 표시·오류 문구와 연결·타이머 수명을 맡는다. 채팅 타임라인은 연결 수명에 묶여 행사방 화면에 둔다([ADR 0008](../adr/0008-pinia-state.md)) | 화면마다 API 호출: 호스트 탭마다 같은 행사를 다시 읽고 바꾼 결과가 탭 사이에 바로 반영되지 않는다 |
| 채팅 연결 | STOMP CONNECT에 CSRF, 하트비트 10초, 4401이면 재연결 중단, ERROR면 재시도 안 함 | `@stomp/stompjs` 7. `src/chat/connection.js`가 연결 하나에 방 구독 여러 개와 개인 응답 채널 하나를 관리 | 직접 STOMP 프레임 처리: 하트비트와 재연결을 다시 만들어야 한다 |
| 화면 모양 | 색, 글꼴, 버튼, 카드 | `src/styles/theme.css`의 CSS 변수(`--qk-*`)와 `qk-btn`, `qk-card`, `qk-chip` | UI 라이브러리: 시안과 맞추는 비용이 더 크다 |

## 다크·라이트 테마

두 모드를 둔다(#161). 기본은 기기 설정(`prefers-color-scheme`)을 따르고, 사용자가 고르면 `localStorage`의 `qkok.theme`에 기억한다.

- 색 값은 `src/styles/theme.css`의 토큰에만 있다. `:root`가 다크, `:root[data-theme='light']`와 기기 설정이 라이트일 때의 `@media` 블록이 라이트다. 두 라이트 블록은 같은 값이어야 하며 테스트가 확인한다.
- 화면은 고정 색(`#...`) 대신 토큰을 쓴다. 강조색을 글자나 얇은 선으로 쓸 때는 `--qk-accent-text`(라이트에서 진한 초록), 버튼 바탕은 `--qk-accent`를 쓴다. 보조 버튼은 `--qk-secondary-bg`·`--qk-on-secondary`, 비활성은 `--qk-disabled-*`, 위험 동작의 테두리는 `--qk-danger-line`이다.
- `src/stores/theme.js`(Pinia)가 선택을 들고 `src/theme/theme.js`의 규칙으로 `<html data-theme>`과 `theme-color`를 바꾸고, `ThemeToggle.vue`가 시스템·라이트·다크를 고른다. 지금은 홈에 있고 참여자 화면에서 마이페이지(C12) 등으로 옮긴다.
- `index.html`의 인라인 스크립트가 첫 화면 전에 같은 규칙을 적용해 깜빡임을 막는다.

## 로컬 실행

Vite 개발 서버가 `/api`, `/oauth2`, `/login/oauth2`를 API(8080)로, `/ws`를 Chat(8081)으로 프록시한다. 화면과 서버가 같은 출처(`http://localhost:5173`)가 되어 쿠키와 Chat의 Origin 검사가 운영(Nginx)과 같게 동작한다. 대상 주소는 `QKOK_API_TARGET`, `QKOK_CHAT_TARGET`으로 바꿀 수 있다. 실제 [Google 로그인](auth-01-google-login.md)을 확인할 때는 화면과 API를 같은 HTTPS 출처로 제공하고, 해당 출처의 `/login/oauth2/code/google` 주소를 서버 설정과 Google 콘솔에 동일하게 등록한다.

## 검증

- 단위 테스트 17개: CSRF 첨부와 403 재시도(한 번만), 오류 변환과 401 처리, 돌아갈 주소 저장과 외부 주소 차단, 로그인 실패 뒤 재시도 시 돌아갈 주소 유지, 로그아웃 503과 응답 유실 재시도, 라우터의 로그인 이동과 서버 장애 안내 뒤 재확인, STOMP 연결(CSRF 조회 실패 시 정지, 4401 시 재연결 중단, 같은 방 재구독, 개인 채널 먼저 구독, 종료 뒤 처리기 차단).
- 브라우저에서 서버 없이 `/`를 열면 `/login?next=/`로 이동하고 로그인 화면이 시안대로 표시되는 것을 확인했다.
- 실제 Google 로그인, CSRF 쿠키 발급, STOMP 연결은 백엔드와 함께 화면 작업에서 확인한다.
