// 내 당첨(GIFT-08)과 수령 확인(GIFT-10). 행사방도 행사별 당첨으로 새 당첨을 알아챈다.
import { defineStore } from 'pinia'
import { ref } from 'vue'

import { api } from '../api/http.js'

export const useWinsStore = defineStore('wins', () => {
  // 전체 당첨 목록. 아직 읽지 않았으면 null.
  const all = ref(null)
  // 행사 ID → 그 행사의 내 당첨
  const byEvent = ref({})

  async function load() {
    all.value = await api.get('/api/me/wins')
    return all.value
  }

  async function loadForEvent(eventId) {
    const wins = await api.get(`/api/me/wins?eventId=${eventId}`)
    byEvent.value[eventId] = wins
    return wins
  }

  /** 쿠폰 이미지 서명 URL은 60초 만료이고 민감해 store에 두지 않고 돌려주기만 한다. */
  function openCoupon(winnerId) {
    return api.get(`/api/me/wins/${winnerId}/coupon`)
  }

  async function claim(winnerId) {
    const claimed = await api.post(`/api/me/wins/${winnerId}/claim`)
    for (const list of [all.value, ...Object.values(byEvent.value)]) {
      const win = list?.find((item) => item.winnerId === winnerId)
      if (win) {
        win.status = claimed.status
      }
    }
    return claimed
  }

  function $reset() {
    all.value = null
    byEvent.value = {}
  }

  return { all, byEvent, load, loadForEvent, openCoupon, claim, $reset }
})
