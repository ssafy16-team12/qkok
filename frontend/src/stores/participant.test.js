import { createPinia, setActivePinia } from 'pinia'
import { afterEach, beforeEach, expect, test, vi } from 'vitest'

import { clearCsrfToken } from '../api/http.js'
import { useBoardStore } from './board.js'
import { useMyEventsStore } from './myEvents.js'
import { useMyQuestionsStore } from './myQuestions.js'
import { useNotificationsStore } from './notifications.js'
import { useRoomStore } from './room.js'
import { useWinsStore } from './wins.js'

const reply = (status, body) =>
  Promise.resolve(new Response(body ? JSON.stringify(body) : null, { status }))

beforeEach(() => {
  setActivePinia(createPinia())
  clearCsrfToken()
  vi.stubGlobal('fetch', vi.fn())
})

afterEach(() => {
  vi.unstubAllGlobals()
})

const roomResponse = (status = 'LIVE') => ({
  id: 7,
  title: '행사',
  status,
  myRole: 'PARTICIPANT',
  activeGiveaways: [
    { id: 1, type: 'RANDOM', prizeName: '커피', capacity: 3, status: 'OPEN' },
  ],
})

test('행사방을 다시 읽는 동안 받은 종료와 경품 이벤트를 응답에 덧씌운다', async () => {
  const rooms = useRoomStore()
  let resolve
  fetch.mockReturnValueOnce(new Promise((done) => (resolve = done)))

  const loading = rooms.load(7)
  rooms.applyMessage(7, {
    type: 'GIVEAWAY_CLOSED',
    giveawayId: 1,
    status: 'CLOSED',
  })
  rooms.applyMessage(7, { type: 'EVENT_ENDED' })
  resolve(new Response(JSON.stringify(roomResponse())))
  await loading

  expect(rooms.room(7).event.status).toBe('ENDED')
  expect(rooms.room(7).giveaways[0].status).toBe('CLOSED')
})

test('읽은 뒤 받은 방 이벤트를 반영하고, 다시 들어오면 서버 상태부터 읽는다', async () => {
  const rooms = useRoomStore()
  fetch.mockReturnValueOnce(reply(200, roomResponse()))
  await rooms.load(7)

  rooms.applyMessage(7, {
    type: 'GIVEAWAY_ANNOUNCED',
    giveawayId: 2,
    giveawayType: 'FIRST_COME',
    prizeName: '케이크',
    capacity: 1,
    status: 'SCHEDULED',
  })
  expect(rooms.room(7).giveaways.map((g) => g.id)).toEqual([1, 2])
  rooms.applyMessage(8, { type: 'EVENT_ENDED' })
  expect(rooms.room(8)).toBeNull()

  rooms.reset(7)
  expect(rooms.room(7)).toBeNull()
})

test('수령 확인은 전체 당첨과 행사별 당첨 목록에 함께 반영된다', async () => {
  const wins = useWinsStore()
  const win = { winnerId: 5, status: 'ASSIGNED' }
  fetch
    .mockReturnValueOnce(reply(200, [{ ...win }]))
    .mockReturnValueOnce(reply(200, [{ ...win }]))
    .mockReturnValueOnce(reply(200, { token: 't' }))
    .mockReturnValueOnce(reply(200, { winnerId: 5, status: 'CLAIMED' }))
  await wins.load()
  await wins.loadForEvent(7)

  await wins.claim(5)

  expect(wins.all[0].status).toBe('CLAIMED')
  expect(wins.byEvent[7][0].status).toBe('CLAIMED')
  expect(fetch.mock.calls[3][0]).toBe('/api/me/wins/5/claim')
})

test('쿠폰 이미지 주소는 store에 두지 않고 돌려주기만 한다', async () => {
  const wins = useWinsStore()
  fetch.mockReturnValueOnce(reply(200, { imageUrl: 'https://s3/x' }))

  expect(await wins.openCoupon(5)).toEqual({ imageUrl: 'https://s3/x' })
  expect(wins.all).toBeNull()
})

test('알림은 첫 쪽이면 바꾸고 다음 쪽이면 이어 붙인다', async () => {
  const notifications = useNotificationsStore()
  fetch
    .mockReturnValueOnce(reply(200, { items: [{ id: 3 }], nextBefore: 3 }))
    .mockReturnValueOnce(reply(200, { items: [{ id: 1 }], nextBefore: null }))
    .mockReturnValueOnce(reply(200, { items: [{ id: 4 }], nextBefore: 4 }))

  await notifications.load()
  await notifications.load(notifications.nextBefore)
  expect(notifications.items.map((item) => item.id)).toEqual([3, 1])
  expect(notifications.nextBefore).toBeNull()
  expect(fetch.mock.calls[1][0]).toBe('/api/me/notifications?before=3')

  await notifications.load()
  expect(notifications.items.map((item) => item.id)).toEqual([4])
})

test('행사에 입장하면 참여 목록을 다음에 새로 읽게 한다', async () => {
  const myEvents = useMyEventsStore()
  fetch
    .mockReturnValueOnce(
      reply(200, [
        { id: 7, title: '행사', status: 'LIVE', myRole: 'HOST', joinedAt: 'x' },
      ]),
    )
    .mockReturnValueOnce(reply(200, { token: 't' }))
    .mockReturnValueOnce(reply(200, { id: 9 }))

  await myEvents.load()
  expect(myEvents.events[0].open).toEqual({
    name: 'host-event',
    params: { eventId: 7 },
  })

  expect(await myEvents.join(9)).toEqual({ id: 9 })
  expect(myEvents.events).toBeNull()
})

test('현황판과 내 질문은 행사별로 따로 보관한다', async () => {
  const boards = useBoardStore()
  const questions = useMyQuestionsStore()
  fetch
    .mockReturnValueOnce(reply(200, { giveaways: ['a'] }))
    .mockReturnValueOnce(reply(200, { giveaways: ['b'] }))
    .mockReturnValueOnce(reply(200, [{ questionId: 1 }]))

  await boards.load(7)
  await boards.load(8)
  await questions.load(7)

  expect(boards.boards[7].giveaways).toEqual(['a'])
  expect(boards.boards[8].giveaways).toEqual(['b'])
  expect(questions.byEvent[7]).toEqual([{ questionId: 1 }])
  expect(fetch.mock.calls[2][0]).toBe('/api/me/questions?eventId=7')
})

test('방을 나갔다 다시 열면 이전 방문의 늦은 응답이 새 상태를 덮어쓰지 않는다', async () => {
  const rooms = useRoomStore()
  let resolveOld
  fetch
    .mockReturnValueOnce(new Promise((done) => (resolveOld = done)))
    .mockReturnValueOnce(reply(200, roomResponse('ENDED')))

  rooms.reset(7)
  const oldVisit = rooms.load(7)
  rooms.reset(7)
  await rooms.load(7)
  resolveOld(new Response(JSON.stringify(roomResponse('LIVE'))))
  await oldVisit

  expect(rooms.room(7).event.status).toBe('ENDED')
})

test('계정 데이터를 비운 뒤 도착한 행사방 응답은 반영하지 않는다', async () => {
  const rooms = useRoomStore()
  let resolve
  fetch.mockReturnValueOnce(new Promise((done) => (resolve = done)))

  const loading = rooms.load(7)
  rooms.$reset()
  resolve(new Response(JSON.stringify(roomResponse())))
  await loading

  expect(rooms.room(7)).toBeNull()
})

test('수령 확인 전에 보낸 목록 요청이 늦게 와도 수령 완료를 되돌리지 않는다', async () => {
  const wins = useWinsStore()
  let resolveList
  fetch
    .mockReturnValueOnce(new Promise((done) => (resolveList = done)))
    .mockReturnValueOnce(reply(200, { token: 't' }))
    .mockReturnValueOnce(reply(200, { winnerId: 5, status: 'CLAIMED' }))
  wins.all = [{ winnerId: 5, status: 'ASSIGNED' }]

  const refreshing = wins.load()
  await wins.claim(5)
  resolveList(
    new Response(
      JSON.stringify([
        { winnerId: 5, status: 'ASSIGNED' },
        { winnerId: 6, status: 'ASSIGNED' },
      ]),
    ),
  )
  await refreshing

  expect(wins.all.map((win) => win.status)).toEqual(['CLAIMED', 'ASSIGNED'])
})

test('당첨 데이터를 비운 뒤 도착한 목록 응답은 반영하지 않는다', async () => {
  const wins = useWinsStore()
  let resolve
  fetch.mockReturnValueOnce(new Promise((done) => (resolve = done)))

  const loading = wins.load()
  wins.$reset()
  resolve(new Response(JSON.stringify([{ winnerId: 5, status: 'ASSIGNED' }])))
  await loading

  expect(wins.all).toBeNull()
})

test('홈의 행사 목록을 읽는 중 계정이 바뀌면 이전 응답으로 다시 채우지 않는다', async () => {
  const events = useMyEventsStore()
  fetch.mockReturnValueOnce(reply(200, [roomResponse()]))
  const pending = events.load()
  events.$reset()
  await pending
  expect(events.events).toBeNull()
})
