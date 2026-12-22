// 호스트 화면 공통: 행사 정보와 호스트 권한 확인. 상태는 stores/hostEvent.js(Pinia)에 있다.
import { computed } from 'vue'

import { useHostEventStore } from '../stores/hostEvent.js'

/** 행사를 읽고 호스트인지 확인한다. 실패 이유는 `problem`에 화면 문구로 담는다. */
export function useHostEvent(eventId) {
  const store = useHostEventStore()
  const event = computed(() => store.entry(eventId).event)

  return {
    event,
    problem: computed(() => store.entry(eventId).problem),
    load: () => store.load(eventId),
    live: computed(() => event.value?.status === 'LIVE'),
    ended: computed(() => event.value?.status === 'ENDED'),
  }
}

export { errorMessage, eventProblem } from './errors.js'
