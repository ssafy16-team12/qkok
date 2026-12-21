// 행사방 경품 상태(PRIZE-04, PRIZE-05). 입장 응답의 activeGiveaways에서 시작해 방 이벤트로 갱신한다.
// 이벤트에는 바뀐 뒤의 status가 들어 있어 순서가 섞여 도착해도 상태로 판단한다(SPEC 8.3).

export function fromActive(activeGiveaways = []) {
  return activeGiveaways.map((g) => ({
    id: g.id,
    type: g.type,
    prizeName: g.prizeName,
    capacity: g.capacity,
    effectiveCapacity: g.effectiveCapacity ?? null,
    winnerCount: g.winnerCount ?? 0,
    status: g.status,
  }))
}

/** 방 이벤트를 반영한 새 목록을 돌려준다. 경품 이벤트가 아니면 null. */
export function applyRoomEvent(giveaways, event) {
  switch (event.type) {
    case 'GIVEAWAY_ANNOUNCED':
      if (giveaways.some((g) => g.id === event.giveawayId)) {
        return giveaways
      }
      return [
        ...giveaways,
        {
          id: event.giveawayId,
          type: event.giveawayType,
          prizeName: event.prizeName,
          capacity: event.capacity,
          effectiveCapacity: null,
          winnerCount: 0,
          status: event.status,
        },
      ]
    case 'GIVEAWAY_OPENED':
    case 'GIVEAWAY_CLOSED':
    case 'GIVEAWAY_DRAWN':
    case 'GIVEAWAY_REOPENED':
      return giveaways.map((g) =>
        g.id === event.giveawayId && moves(g.status, event)
          ? {
              ...g,
              status: event.status,
              winnerCount: event.winnerCount ?? g.winnerCount,
            }
          : g,
      )
    default:
      return null
  }
}

/**
 * 다시 읽은 activeGiveaways에 읽는 동안 도착한 방 이벤트를 덧씌운다.
 * 응답이 이벤트보다 옛 상태일 수 있다. 상태는 앞으로만 가므로 다시 적용해도 안전하다.
 */
export function reconcile(activeGiveaways, eventsDuringLoad) {
  return eventsDuringLoad.reduce(
    (list, event) => applyRoomEvent(list, event) ?? list,
    fromActive(activeGiveaways),
  )
}

/**
 * 이벤트만으로는 화면을 맞출 수 없어 다시 읽는다.
 * - 선착순 시작: 재고로 줄어든 당첨 인원(effectiveCapacity)이 이벤트에 없다.
 * - 장애 복구의 다시 열기: 마감된 경품은 입장 응답에 없어 목록에 없을 수 있다.
 */
export function refreshesGiveaways(event) {
  return event.type === 'GIVEAWAY_OPENED' || event.type === 'GIVEAWAY_REOPENED'
}

/** 당첨 여부를 다시 확인해야 하는 이벤트: 선착순 마감과 랜덤 추첨 완료. */
export function decidesWinners(event) {
  return event.type === 'GIVEAWAY_CLOSED' || event.type === 'GIVEAWAY_DRAWN'
}

/** 배너에 보일 경품: 진행 중이 먼저, 다음은 준비 중. */
export function bannerGiveaways(giveaways) {
  const rank = { OPEN: 0, SCHEDULED: 1 }
  return giveaways
    .filter((g) => g.status in rank)
    .sort((a, b) => rank[a.status] - rank[b.status] || a.id - b.id)
}

// 상태는 앞으로만 간다. 늦게 도착한 옛 이벤트(예: 마감 뒤 시작)는 무시한다.
// 예외는 장애 복구로 랜덤 마감을 되돌리는 REOPENED(CLOSED에서 OPEN, 추첨 전에만)다.
const ORDER = { SCHEDULED: 0, OPEN: 1, CLOSED: 2, DRAWN: 3, CANCELLED: 3 }

function moves(current, event) {
  if (event.type === 'GIVEAWAY_REOPENED') {
    return current === 'CLOSED'
  }
  return (ORDER[event.status] ?? 0) > (ORDER[current] ?? 0)
}
