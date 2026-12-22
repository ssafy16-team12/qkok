// 호스트의 경품 목록과 생성·시작·마감(PRIZE-01~04·08). 대시보드·경품·쿠폰 화면이 함께 쓴다.
import { defineStore } from 'pinia'
import { ref } from 'vue'

import { hostApi } from '../host/api.js'

export const useHostGiveawaysStore = defineStore('hostGiveaways', () => {
  // 행사 ID(문자열) → 경품 목록. 아직 읽지 않았으면 없음.
  const byEvent = ref({})

  function list(eventId) {
    return byEvent.value[String(eventId)] ?? []
  }

  function loaded(eventId) {
    return String(eventId) in byEvent.value
  }

  function find(eventId, giveawayId) {
    return (
      list(eventId).find((card) => String(card.id) === String(giveawayId)) ??
      null
    )
  }

  async function load(eventId) {
    byEvent.value[String(eventId)] = await hostApi.findGiveaways(eventId)
    return byEvent.value[String(eventId)]
  }

  function create(eventId, giveaway) {
    return hostApi.createGiveaway(eventId, giveaway)
  }

  function start(giveawayId) {
    return hostApi.startGiveaway(giveawayId)
  }

  function close(giveawayId) {
    return hostApi.closeGiveaway(giveawayId)
  }

  function $reset() {
    byEvent.value = {}
  }

  return { byEvent, list, loaded, find, load, create, start, close, $reset }
})
