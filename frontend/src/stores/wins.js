// 내 당첨(GIFT-08)과 수령 확인(GIFT-10). 행사방도 행사별 당첨으로 새 당첨을 알아챈다.
import { defineStore } from 'pinia'
import { ref } from 'vue'

import { api } from '../api/http.js'

export const useWinsStore = defineStore('wins', () => {
  // 전체 당첨 목록. 아직 읽지 않았으면 null.
  const all = ref(null)
  // 행사 ID → 그 행사의 내 당첨
  const byEvent = ref({})
  // 이 앱에서 수령 확인을 마친 당첨. 상태는 ASSIGNED → CLAIMED로 앞으로만 가므로,
  // 수령 확인 전에 보낸 목록 요청이 늦게 와도 CLAIMED를 되돌리지 않는다.
  const claimedIds = new Set()
  // 계정 데이터를 비우면 올려, 비우기 전에 보낸 목록 요청의 응답을 버린다.
  let epoch = 0

  async function load() {
    const started = epoch
    const wins = await api.get('/api/me/wins')
    if (started === epoch) {
      all.value = withClaims(wins)
    }
    return all.value
  }

  async function loadForEvent(eventId) {
    const started = epoch
    const wins = withClaims(await api.get(`/api/me/wins?eventId=${eventId}`))
    if (started === epoch) {
      byEvent.value[eventId] = wins
    }
    return wins
  }

  /** 쿠폰 이미지 서명 URL은 60초 만료이고 민감해 store에 두지 않고 돌려주기만 한다. */
  function openCoupon(winnerId) {
    return api.get(`/api/me/wins/${winnerId}/coupon`)
  }

  async function claim(winnerId) {
    const claimed = await api.post(`/api/me/wins/${winnerId}/claim`)
    if (claimed.status === 'CLAIMED') {
      claimedIds.add(winnerId)
    }
    for (const list of [all.value, ...Object.values(byEvent.value)]) {
      const win = list?.find((item) => item.winnerId === winnerId)
      if (win) {
        win.status = claimed.status
      }
    }
    return claimed
  }

  function withClaims(wins) {
    return wins.map((win) =>
      claimedIds.has(win.winnerId) && win.status !== 'CLAIMED'
        ? { ...win, status: 'CLAIMED' }
        : win,
    )
  }

  function $reset() {
    epoch += 1
    claimedIds.clear()
    all.value = null
    byEvent.value = {}
  }

  return { all, byEvent, load, loadForEvent, openCoupon, claim, $reset }
})
