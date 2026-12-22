// 로그인 상태(AUTH-02), 로그인, 로그아웃(AUTH-03), 닉네임 수정(AUTH-09), 회원 탈퇴. 참여자와 호스트 화면이 함께 쓴다.
import { reactive } from 'vue'

import { ApiError, api, clearCsrfToken } from '../api/http.js'

export const session = reactive({ user: null, checked: false })

const NEXT_PATH_KEY = 'qkok.nextPath'
const LOGOUT_RETRIES = 3
export const NICKNAME_MIN = 2
export const NICKNAME_MAX = 20

/** 성공이나 401일 때만 확인을 끝낸다. 서버 장애면 checked를 그대로 두어 다음 이동에서 다시 확인한다. */
export async function loadSession() {
  try {
    session.user = await api.get('/api/me')
  } catch (error) {
    if (!(error instanceof ApiError) || error.status !== 401) {
      throw error
    }
    session.user = null
  }
  session.checked = true
  return session.user
}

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

/** 503이나 응답 유실이면 같은 CSRF 값으로 다시 보낸다(SPEC 8.2 로그아웃 4). 401이면 이미 끝난 것이다. */
export async function logout() {
  await endSession(
    () => api.post('/api/logout'),
    () => true,
  )
}

/**
 * 회원 탈퇴. 서버는 계정을 익명화해 커밋한 뒤 로그아웃과 같은 방식으로 연결 종료를 확인한다.
 * 종료 확인이 503(LOGOUT_UNAVAILABLE)이면 탈퇴는 이미 커밋된 것이므로 같은 요청을 다시 보내 정리만 마저 한다.
 * 그 응답을 받은 뒤의 401만 완료로 본다. 다른 실패(인증 확인 503, 응답 유실) 뒤의 401은 계정이 남아 있을 수 있어
 * 완료로 보지 않는다.
 */
export const WITHDRAWAL_UNCONFIRMED = 'WITHDRAWAL_UNCONFIRMED'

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

export async function withdraw() {
  await endSession(
    () => api.delete('/api/me'),
    (failures) => failures.some(isCommittedWithdrawal),
    () =>
      new ApiError(
        401,
        WITHDRAWAL_UNCONFIRMED,
        '탈퇴가 끝났는지 확인하지 못했어요. 다시 로그인해 확인해 주세요.',
      ),
  )
}

function isCommittedWithdrawal(error) {
  return (
    error instanceof ApiError &&
    error.status === 503 &&
    error.code === 'LOGOUT_UNAVAILABLE'
  )
}

/** 앞뒤 공백을 뺀 2~20자(이모지 등은 한 글자)만 받는다. 서버도 같은 기준으로 검사한다. */
export function validNickname(value) {
  const length = [...value.trim()].length
  return length >= NICKNAME_MIN && length <= NICKNAME_MAX
}

export async function updateNickname(nickname) {
  const updated = await api.patch('/api/me', { nickname: nickname.trim() })
  if (session.user) {
    session.user = { ...session.user, nickname: updated.nickname }
  }
  return updated
}

/**
 * 503이나 응답 유실이면 다시 보낸다. 401은 앞선 실패들(failures)로 이미 끝났다고 판단할 수 있을 때만
 * 완료로 보고, 아니면 unconfirmed가 만든 오류를 던진다.
 */
async function endSession(
  send,
  completedBy401,
  unconfirmed = (error) => error,
) {
  const failures = []
  for (let attempt = 1; ; attempt++) {
    try {
      await send()
      break
    } catch (error) {
      if (error instanceof ApiError && error.status === 401) {
        if (completedBy401(failures)) {
          break
        }
        throw unconfirmed(error)
      }
      failures.push(error)
      const lost = !(error instanceof ApiError)
      const retry = lost || error.status === 503
      if (!retry || attempt >= LOGOUT_RETRIES) {
        throw error
      }
    }
  }
  clearCsrfToken()
  session.user = null
}

/** 채팅 연결이 4401(로그아웃, 만료)로 끊기면 서버 세션이 이미 끝났다. 로그인 화면으로 가기 전에 지운다. */
export function expireSession() {
  clearCsrfToken()
  session.user = null
  session.checked = true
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
