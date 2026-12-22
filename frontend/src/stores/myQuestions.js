// 행사별 내 질문과 묶음의 답변 상태(QA-11).
import { defineStore } from 'pinia'
import { ref } from 'vue'

import { api } from '../api/http.js'

export const useMyQuestionsStore = defineStore('myQuestions', () => {
  // 행사 ID → 내 질문 목록
  const byEvent = ref({})

  async function load(eventId) {
    byEvent.value[eventId] = await api.get(
      `/api/me/questions?eventId=${eventId}`,
    )
    return byEvent.value[eventId]
  }

  function $reset() {
    byEvent.value = {}
  }

  return { byEvent, load, $reset }
})
