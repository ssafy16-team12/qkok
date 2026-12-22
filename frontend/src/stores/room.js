// 참여자 행사방의 행사 정보와 활성 경품(ROOM-06 복원, PRIZE-04·05 배너).
// 채팅 타임라인은 WebSocket 연결과 수명이 같아 행사방 화면(RoomPage)에 둔다.
import { defineStore } from 'pinia'
import { ref } from 'vue'

import { api } from '../api/http.js'
import { applyRoomEvent, reconcile } from '../participant/giveaways.js'

export const useRoomStore = defineStore('room', () => {
  // 행사 ID → { event, giveaways }
  const rooms = ref({})
  // 행사 ID → 다시 읽는 동안 도착한 방 이벤트 목록들. 응답에 덧씌운다.
  const loading = new Map()
  // 행사 ID → 방문 세대. 다시 들어오거나 계정이 바뀌면 올려 이전 방문의 늦은 응답을 버린다.
  const generations = new Map()
  let epoch = 0

  function generation(id) {
    return `${epoch}:${generations.get(id) ?? 0}`
  }

  function room(id) {
    return rooms.value[id] ?? null
  }

  /** 행사방에 들어올 때 이전에 본 상태를 버리고 서버 상태부터 다시 읽는다. */
  function reset(id) {
    generations.set(id, (generations.get(id) ?? 0) + 1)
    loading.delete(id)
    delete rooms.value[id]
  }

  /**
   * 행사와 활성 경품을 읽는다. 읽는 동안 받은 종료·경품 이벤트가 응답보다 최신이므로 덧씌운다.
   * 그사이 방을 다시 열었으면(reset) 이 응답은 이전 방문의 것이라 반영하지 않는다.
   */
  async function load(id) {
    const started = generation(id)
    const during = []
    const pending = loading.get(id) ?? new Set()
    loading.set(id, pending)
    pending.add(during)
    try {
      const loaded = await api.get(`/api/events/${id}`)
      if (generation(id) !== started) {
        return room(id)
      }
      const ended = during.some((message) => message.type === 'EVENT_ENDED')
      rooms.value[id] = {
        event: ended ? { ...loaded, status: 'ENDED' } : loaded,
        giveaways: reconcile(loaded.activeGiveaways, during),
      }
      return rooms.value[id]
    } finally {
      pending.delete(during)
    }
  }

  /** 방 이벤트(/topic/events/{id})를 반영한다. 채팅 묶음(CHAT_BATCH)은 화면이 처리한다. */
  function applyMessage(id, message) {
    for (const during of loading.get(id) ?? []) {
      during.push(message)
    }
    const current = rooms.value[id]
    if (!current) {
      return
    }
    if (message.type === 'EVENT_ENDED') {
      current.event = { ...current.event, status: 'ENDED' }
      return
    }
    const next = applyRoomEvent(current.giveaways, message)
    if (next) {
      current.giveaways = next
    }
  }

  /** 계정이 바뀌면 다 버린다. */
  function $reset() {
    epoch += 1
    loading.clear()
    rooms.value = {}
  }

  return { rooms, room, reset, load, applyMessage, $reset }
})
