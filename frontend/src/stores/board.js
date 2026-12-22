// 행사별 경품 현황판(RESULT).
import { defineStore } from 'pinia'
import { ref } from 'vue'

import { api } from '../api/http.js'

export const useBoardStore = defineStore('board', () => {
  // 행사 ID → 현황판
  const boards = ref({})

  async function load(eventId) {
    boards.value[eventId] = await api.get(`/api/events/${eventId}/board`)
    return boards.value[eventId]
  }

  function $reset() {
    boards.value = {}
  }

  return { boards, load, $reset }
})
