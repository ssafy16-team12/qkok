// 호스트 화면이 함께 쓰는 행사 정보와 호스트 권한 확인(ROOM-01·03·04).
// 대시보드·질문·경품·쿠폰 탭을 옮겨도 마지막으로 읽은 행사를 바로 보이고, 다시 읽은 결과는 모든 탭에 반영된다.
import { defineStore } from 'pinia'
import { ref } from 'vue'

import { hostApi } from '../host/api.js'
import { eventProblem } from '../host/errors.js'
import { recallJoinCode, rememberJoinCode } from '../host/joinCodes.js'

const NOT_HOST = '행사 호스트만 볼 수 있는 화면이에요'

export const useHostEventStore = defineStore('hostEvent', () => {
  // 행사 ID(문자열) → { event, problem }. event는 호스트로 확인된 행사, problem은 화면 문구.
  const events = ref({})
  // 행사 ID(문자열) → 참여 코드. 코드는 개설 응답에만 있어 브라우저에도 보관한다(joinCodes).
  const joinCodes = ref({})

  function entry(eventId) {
    return events.value[String(eventId)] ?? { event: null, problem: '' }
  }

  /** 행사를 읽고 호스트인지 확인한다. 실패 이유는 problem에 화면 문구로 담는다. */
  async function load(eventId) {
    const key = String(eventId)
    try {
      const found = await hostApi.findEvent(eventId)
      events.value[key] =
        found.myRole === 'HOST'
          ? { event: found, problem: '' }
          : { event: null, problem: NOT_HOST }
    } catch (error) {
      events.value[key] = {
        event: entry(key).event,
        problem: eventProblem(error),
      }
    }
    return events.value[key]
  }

  /** 행사를 만들면 호스트가 된다. 개설 응답의 참여 코드를 기억한다. */
  async function create(title) {
    const created = await hostApi.createEvent(title)
    joinCodes.value[String(created.id)] = created.joinCode
    rememberJoinCode(created.id, created.joinCode)
    return created
  }

  /** 이 브라우저에서 만든 행사면 참여 코드를, 아니면 null을 돌려준다. */
  function joinCode(eventId) {
    const key = String(eventId)
    if (!(key in joinCodes.value)) {
      joinCodes.value[key] = recallJoinCode(key)
    }
    return joinCodes.value[key]
  }

  function start(eventId) {
    return hostApi.startEvent(eventId)
  }

  function end(eventId) {
    return hostApi.endEvent(eventId)
  }

  /** 브라우저에 보관한 참여 코드(joinCodes)는 이 브라우저에서 만든 행사의 것이라 남긴다. */
  function $reset() {
    events.value = {}
    joinCodes.value = {}
  }

  return {
    events,
    joinCodes,
    entry,
    load,
    create,
    joinCode,
    start,
    end,
    $reset,
  }
})
