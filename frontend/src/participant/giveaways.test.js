import { expect, test } from 'vitest'

import { applyRoomEvent, bannerGiveaways, fromActive } from './giveaways.js'

const start = fromActive([
  {
    id: 1,
    type: 'FIRST_COME',
    prizeName: '아메리카노',
    capacity: 30,
    status: 'SCHEDULED',
  },
])

test('경품 생성, 시작, 마감 이벤트를 상태로 반영한다', () => {
  let list = applyRoomEvent(start, {
    type: 'GIVEAWAY_ANNOUNCED',
    giveawayId: 2,
    giveawayType: 'RANDOM',
    prizeName: '편의점 5천원권',
    capacity: 3,
    status: 'OPEN',
  })
  list = applyRoomEvent(list, {
    type: 'GIVEAWAY_OPENED',
    giveawayId: 1,
    status: 'OPEN',
  })
  list = applyRoomEvent(list, {
    type: 'GIVEAWAY_CLOSED',
    giveawayId: 2,
    winnerCount: 0,
    status: 'CLOSED',
  })

  expect(list.map((g) => [g.id, g.status])).toEqual([
    [1, 'OPEN'],
    [2, 'CLOSED'],
  ])
  expect(bannerGiveaways(list).map((g) => g.id)).toEqual([1])
})

test('같은 경품 생성 이벤트가 다시 와도 한 번만 넣고 경품 이벤트가 아니면 null', () => {
  const event = {
    type: 'GIVEAWAY_ANNOUNCED',
    giveawayId: 1,
    giveawayType: 'FIRST_COME',
    prizeName: '아메리카노',
    capacity: 30,
    status: 'SCHEDULED',
  }

  expect(applyRoomEvent(start, event)).toHaveLength(1)
  expect(applyRoomEvent(start, { type: 'CHAT_BATCH', items: [] })).toBeNull()
})

test('늦게 도착한 옛 이벤트는 상태를 되돌리지 않고 장애 복구의 다시 열기만 허용한다', () => {
  const closed = applyRoomEvent(start, {
    type: 'GIVEAWAY_CLOSED',
    giveawayId: 1,
    winnerCount: 30,
    status: 'CLOSED',
  })

  const lateOpen = applyRoomEvent(closed, {
    type: 'GIVEAWAY_OPENED',
    giveawayId: 1,
    status: 'OPEN',
  })
  expect(lateOpen[0].status).toBe('CLOSED')

  const reopened = applyRoomEvent(closed, {
    type: 'GIVEAWAY_REOPENED',
    giveawayId: 1,
    status: 'OPEN',
  })
  expect(reopened[0].status).toBe('OPEN')

  const drawn = applyRoomEvent(closed, {
    type: 'GIVEAWAY_DRAWN',
    giveawayId: 1,
    winnerCount: 3,
    status: 'DRAWN',
  })
  const lateClose = applyRoomEvent(drawn, {
    type: 'GIVEAWAY_CLOSED',
    giveawayId: 1,
    winnerCount: 0,
    status: 'CLOSED',
  })
  expect(lateClose[0]).toMatchObject({ status: 'DRAWN', winnerCount: 3 })
})
