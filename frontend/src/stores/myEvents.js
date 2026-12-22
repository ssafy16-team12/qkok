// 참여한 행사 목록(ROOM-05)과 참여 코드 입장(ROOM-02).
import { defineStore } from 'pinia'
import { ref } from 'vue'

import { api } from '../api/http.js'
import { eventEntry } from '../participant/myEvents.js'

export const useMyEventsStore = defineStore('myEvents', () => {
  // 화면에 보일 줄(eventEntry). 아직 읽지 않았으면 null.
  const events = ref(null)

  async function load() {
    events.value = (await api.get('/api/me/events')).map(eventEntry)
    return events.value
  }

  function findByCode(code) {
    return api.get(`/api/events/by-code/${code}`)
  }

  /** 입장하면 참여 목록이 바뀌므로 다음에 목록을 볼 때 새로 읽게 한다. */
  async function join(eventId) {
    const joined = await api.post(`/api/events/${eventId}/join`)
    events.value = null
    return joined
  }

  function $reset() {
    events.value = null
  }

  return { events, load, findByCode, join, $reset }
})
