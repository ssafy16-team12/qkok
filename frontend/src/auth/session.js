// 로그인 흐름의 도움 함수. 로그인 상태 자체는 stores/session.js(Pinia)에 있다.
import { ApiError } from '../api/http.js'

const NEXT_PATH_KEY = 'qkok.nextPath'
export const NICKNAME_MIN = 2
export const NICKNAME_MAX = 20
export const WITHDRAWAL_UNCONFIRMED = 'WITHDRAWAL_UNCONFIRMED'

/**
 * Google 로그인 뒤 서버는 항상 `/`로 돌려보내므로, 돌아갈 화면을 미리 저장한다.
 * nextPath가 없으면(로그인 실패 뒤 다시 시도) 이전에 저장한 값을 그대로 둔다.
 */
export function startLogin(nextPath, location = window.location) {
  if (nextPath !== undefined) {
    storage()?.setItem(NEXT_PATH_KEY, safePath(nextPath))
  }
  location.assign('/oauth2/authorization/google')
}

/** 저장해 둔 돌아갈 화면을 한 번만 꺼낸다. 외부 주소는 받지 않는다. */
export function takeNextPath() {
  const store = storage()
  const path = store?.getItem(NEXT_PATH_KEY)
  store?.removeItem(NEXT_PATH_KEY)
  return path ? safePath(path) : null
}

/** 앞뒤 공백을 뺀 2~20자(이모지 등은 한 글자)만 받는다. 서버도 같은 기준으로 검사한다. */
export function validNickname(value) {
  const length = [...value.trim()].length
  return length >= NICKNAME_MIN && length <= NICKNAME_MAX
}

/**
 * 탈퇴가 확인되지 않은 채 로그인이 풀리면 전역 401 처리가 먼저 로그인 화면으로 보낸다.
 * 화면 안의 오류 문구는 이동하면서 사라지므로 로그인 화면이 안내를 띄우도록 주소에 담아 보낸다.
 * 다시 로그인하면 마이페이지로 돌아와 계정이 남았는지 확인할 수 있다.
 */
export function unconfirmedWithdrawalRoute(error) {
  return error instanceof ApiError && error.code === WITHDRAWAL_UNCONFIRMED
    ? { name: 'login', query: { withdrawal: 'unconfirmed', next: '/me' } }
    : null
}

export function safePath(path) {
  // `//host`와 `/\host`는 브라우저가 다른 사이트 주소로 해석한다.
  return typeof path === 'string' && /^\/(?![/\\])/.test(path) ? path : '/'
}

function storage() {
  try {
    return globalThis.sessionStorage ?? null
  } catch {
    return null
  }
}
