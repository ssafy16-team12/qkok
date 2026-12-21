// 호스트 화면의 갱신. 방 이벤트(/topic/events/{id})가 오면 바로 다시 읽고,
// 놓친 이벤트와 이벤트가 없는 변화(선착순 당첨 수, 질문 묶음)는 주기 조회로 맞춘다.
import { onBeforeUnmount, onMounted } from 'vue'

import { createChatConnection } from '../chat/connection.js'

export const REFRESH_INTERVAL_MS = 5000

/**
 * 화면이 보이는 동안 `load`를 주기적으로 부르고, `roomId`를 주면 방 이벤트도 받는다.
 * 이벤트를 받거나 다시 연결되면 곧바로 `load`를 부른다. `onEvent`로 이벤트를 먼저 볼 수 있다.
 */
export function useLiveRefresh(load, { roomId, onEvent = () => {} } = {}) {
  let timer = null
  let connection = null
  let running = false
  let pending = false

  async function refresh() {
    if (running) {
      pending = true
      return
    }
    running = true
    try {
      await load()
    } finally {
      running = false
      if (pending) {
        pending = false
        refresh()
      }
    }
  }

  function onVisibility() {
    if (document.visibilityState === 'visible') {
      refresh()
    }
  }

  onMounted(() => {
    refresh()
    timer = setInterval(() => {
      if (document.visibilityState === 'visible') {
        refresh()
      }
    }, REFRESH_INTERVAL_MS)
    document.addEventListener('visibilitychange', onVisibility)
    if (roomId !== undefined) {
      connection = createChatConnection({
        onStateChange: (state) => state === 'connected' && refresh(),
      })
      connection.subscribeRoom(roomId, (event) => {
        if (event.type === 'CHAT_BATCH') {
          return
        }
        onEvent(event)
        refresh()
      })
      connection.connect()
    }
  })

  onBeforeUnmount(() => {
    clearInterval(timer)
    document.removeEventListener('visibilitychange', onVisibility)
    connection?.disconnect()
  })

  return { refresh }
}
