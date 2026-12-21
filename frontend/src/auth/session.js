// 로그인 상태(AUTH-02)와 로그인, 로그아웃(AUTH-03). 참여자와 호스트 화면이 함께 쓴다.
import { reactive } from 'vue'

import { ApiError, api, clearCsrfToken } from '../api/http.js'

export const session = reactive({ user: null, checked: false })

const NEXT_PATH_KEY = 'qkok.nextPath'
const LOGOUT_RETRIES = 3

export async function loadSession() {
  try {
    session.user = await api.get('/api/me')
  } catch (error) {
    if (!(error instanceof ApiError) || error.status !== 401) {
      throw error
    }
    session.user = null
  } finally {
    session.checked = true
  }
  return session.user
}

/** Google 로그인 뒤 서버는 항상 `/`로 돌려보내므로, 돌아갈 화면을 미리 저장한다. */
export function startLogin(nextPath = '/', location = window.location) {
  storage()?.setItem(NEXT_PATH_KEY, safePath(nextPath))
  location.assign('/oauth2/authorization/google')
}

/** 저장해 둔 돌아갈 화면을 한 번만 꺼낸다. 외부 주소는 받지 않는다. */
export function takeNextPath() {
  const store = storage()
  const path = store?.getItem(NEXT_PATH_KEY)
  store?.removeItem(NEXT_PATH_KEY)
  return path ? safePath(path) : null
}

/** 503이면 같은 CSRF 값으로 다시 보낸다(SPEC 8.2 로그아웃 4). */
export async function logout() {
  for (let attempt = 1; ; attempt++) {
    try {
      await api.post('/api/logout')
      break
    } catch (error) {
      const retry = error instanceof ApiError && error.status === 503
      if (!retry || attempt >= LOGOUT_RETRIES) {
        if (error instanceof ApiError && error.status === 401) {
          break
        }
        throw error
      }
    }
  }
  clearCsrfToken()
  session.user = null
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
