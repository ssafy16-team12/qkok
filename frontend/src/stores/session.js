// 로그인 상태(AUTH-02), 로그아웃(AUTH-03), 닉네임 수정(AUTH-09), 회원 탈퇴. 참여자와 호스트 화면이 함께 쓴다.
import { defineStore } from 'pinia'
import { ref } from 'vue'

import { ApiError, api, clearCsrfToken } from '../api/http.js'
import { WITHDRAWAL_UNCONFIRMED } from '../auth/session.js'
import { clearAccountData } from './account.js'

const LOGOUT_RETRIES = 3

export const useSessionStore = defineStore('session', () => {
  const user = ref(null)
  // 로그인 여부를 서버에 확인했는지. 서버 장애로 모르면 false로 두어 다음 이동에서 다시 확인한다.
  const checked = ref(false)

  /** 성공이나 401일 때만 확인을 끝낸다. 서버 장애면 checked를 그대로 두어 다음 이동에서 다시 확인한다. */
  async function load() {
    try {
      user.value = await api.get('/api/me')
    } catch (error) {
      if (!(error instanceof ApiError) || error.status !== 401) {
        throw error
      }
      user.value = null
    }
    checked.value = true
    return user.value
  }

  /** 503이나 응답 유실이면 같은 CSRF 값으로 다시 보낸다(SPEC 8.2 로그아웃 4). 401이면 이미 끝난 것이다. */
  async function logout() {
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
  async function withdraw() {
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

  async function updateNickname(nickname) {
    const updated = await api.patch('/api/me', { nickname: nickname.trim() })
    if (user.value) {
      user.value = { ...user.value, nickname: updated.nickname }
    }
    return updated
  }

  /** 채팅 연결이 4401(로그아웃, 만료)로 끊기면 서버 세션이 이미 끝났다. 로그인 화면으로 가기 전에 지운다. */
  function expire() {
    clearCsrfToken()
    clear()
    checked.value = true
  }

  /** 다른 요청이 401을 받아 로그인이 풀린 것을 알았을 때. */
  function signedOut() {
    clear()
  }

  /** 로그인 사용자와 그 계정의 도메인 데이터를 함께 지운다. */
  function clear() {
    user.value = null
    clearAccountData()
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
    clear()
  }

  return {
    user,
    checked,
    load,
    logout,
    withdraw,
    updateNickname,
    expire,
    signedOut,
  }
})

function isCommittedWithdrawal(error) {
  return (
    error instanceof ApiError &&
    error.status === 503 &&
    error.code === 'LOGOUT_UNAVAILABLE'
  )
}
