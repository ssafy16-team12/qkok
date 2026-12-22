// 알림 목록(NOTI-03). 최신순으로 쌓고 다음 쪽은 nextBefore로 읽는다.
import { defineStore } from 'pinia'
import { ref } from 'vue'

import { api } from '../api/http.js'

export const useNotificationsStore = defineStore('notifications', () => {
  const items = ref([])
  const nextBefore = ref(null)

  /** before가 없으면 첫 쪽으로 바꾸고, 있으면 이어 붙인다. */
  async function load(before = null) {
    const query = before === null ? '' : `?before=${encodeURIComponent(before)}`
    const page = await api.get(`/api/me/notifications${query}`)
    items.value = before === null ? page.items : [...items.value, ...page.items]
    nextBefore.value = page.nextBefore ?? null
  }

  function $reset() {
    items.value = []
    nextBefore.value = null
  }

  return { items, nextBefore, load, $reset }
})
