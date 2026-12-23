import { computed, ref } from 'vue'

import { useHostGiveawaysStore } from '../stores/hostGiveaways.js'
import { errorMessage, useHostEvent } from './event.js'
import { useLiveRefresh } from './live.js'
import { sortGiveaways } from './model.js'

// 선착순·추첨과 쿠폰 관리 모두 행사별 목록 한 번으로 갱신한다.
// 개별 쿠폰과 수령자 정보는 상세 화면에서만 조회한다.
export function useHostGiveawayList(eventId) {
  const { problem, load: loadEvent, live } = useHostEvent(eventId)
  const store = useHostGiveawaysStore()
  const cards = computed(() => sortGiveaways(store.list(eventId)))
  const loaded = computed(() => store.loaded(eventId))
  const loadError = ref('')

  async function load() {
    await loadEvent()
    if (problem.value) return
    try {
      await store.load(eventId)
      loadError.value = ''
    } catch (failure) {
      loadError.value = errorMessage(failure)
    }
  }

  const { refresh } = useLiveRefresh(load, { roomId: eventId })
  const error = computed(() => problem.value || loadError.value)
  return { cards, loaded, live, error, refresh }
}
