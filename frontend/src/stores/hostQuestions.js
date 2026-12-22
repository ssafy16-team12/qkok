// 호스트의 질문 묶음과 묶이지 않은 질문(QA-05·07~10), 답변 시작·완료.
import { defineStore } from 'pinia'
import { ref } from 'vue'

import { hostApi } from '../host/api.js'
import { QUESTION_FILTERS, unassignedGroups } from '../host/model.js'

const ACTIVE = ['OPEN', 'ANSWERING']

export const useHostQuestionsStore = defineStore('hostQuestions', () => {
  // 행사 ID(문자열) → 모든 상태의 질문 묶음 / 묶이지 않은 질문 단계 / 답변 대기·중인 묶음(대시보드 요약)
  const groups = ref({})
  const unassigned = ref({})
  const active = ref({})

  function groupsOf(eventId) {
    return groups.value[String(eventId)] ?? []
  }

  function unassignedOf(eventId) {
    return unassigned.value[String(eventId)] ?? []
  }

  function activeOf(eventId) {
    return active.value[String(eventId)] ?? []
  }

  function loaded(eventId) {
    return String(eventId) in groups.value
  }

  /** 질문 화면: 모든 묶음과 검증 대기·묶기 대기 질문을 함께 읽는다. */
  async function load(eventId) {
    const [all, unverified, ungrouped] = await Promise.all([
      hostApi.findQuestionGroups(eventId, QUESTION_FILTERS[0].statuses),
      hostApi.findUnverifiedQuestions(eventId),
      hostApi.findUngroupedQuestions(eventId),
    ])
    const key = String(eventId)
    groups.value[key] = all
    unassigned.value[key] = unassignedGroups([...unverified, ...ungrouped])
    active.value[key] = all.filter((group) => ACTIVE.includes(group.status))
  }

  /** 대시보드: 답변 대기·중인 묶음만 읽는다. */
  async function loadActive(eventId) {
    active.value[String(eventId)] = await hostApi.findQuestionGroups(
      eventId,
      ACTIVE,
    )
    return active.value[String(eventId)]
  }

  function startAnswer(groupId) {
    return hostApi.startAnswer(groupId)
  }

  function endAnswer(groupId) {
    return hostApi.endAnswer(groupId)
  }

  function $reset() {
    groups.value = {}
    unassigned.value = {}
    active.value = {}
  }

  return {
    $reset,
    groups,
    unassigned,
    active,
    groupsOf,
    unassignedOf,
    activeOf,
    loaded,
    load,
    loadActive,
    startAnswer,
    endAnswer,
  }
})
