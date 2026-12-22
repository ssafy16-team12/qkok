import { createPinia, setActivePinia } from 'pinia'
import { afterEach, beforeEach, expect, test, vi } from 'vitest'

import { clearCsrfToken } from '../api/http.js'
import { useHostEvent } from '../host/event.js'
import { useCouponsStore } from './coupons.js'
import { useHostEventStore } from './hostEvent.js'
import { useHostGiveawaysStore } from './hostGiveaways.js'
import { useHostQuestionsStore } from './hostQuestions.js'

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

test('호스트 탭들은 같은 행사 정보를 보고, 한 탭이 다시 읽으면 모두 바뀐다', async () => {
  const dashboard = useHostEvent('7')
  const giveawaysTab = useHostEvent('7')
  fetch
    .mockReturnValueOnce(
      reply(200, { id: 7, status: 'SCHEDULED', myRole: 'HOST' }),
    )
    .mockReturnValueOnce(reply(200, { id: 7, status: 'LIVE', myRole: 'HOST' }))

  await dashboard.load()
  expect(giveawaysTab.event.value.status).toBe('SCHEDULED')
  expect(giveawaysTab.live.value).toBe(false)

  await giveawaysTab.load()
  expect(dashboard.live.value).toBe(true)
})

test('호스트가 아니면 행사를 보이지 않고, 다시 읽다 실패하면 보던 행사를 두고 이유만 알린다', async () => {
  const store = useHostEventStore()
  fetch
    .mockReturnValueOnce(
      reply(200, { id: 7, status: 'LIVE', myRole: 'PARTICIPANT' }),
    )
    .mockReturnValueOnce(reply(200, { id: 8, status: 'LIVE', myRole: 'HOST' }))
    .mockReturnValueOnce(reply(404, { code: 'NOT_FOUND', message: 'x' }))

  await store.load(7)
  expect(store.entry(7)).toEqual({
    event: null,
    problem: '행사 호스트만 볼 수 있는 화면이에요',
  })

  await store.load(8)
  await store.load(8)
  expect(store.entry('8').event.id).toBe(8)
  expect(store.entry('8').problem).toBe('행사를 찾을 수 없어요')
})

test('경품 목록은 대시보드·경품·쿠폰 화면이 행사별로 함께 쓴다', async () => {
  const giveaways = useHostGiveawaysStore()
  fetch.mockReturnValueOnce(
    reply(200, [
      { id: 1, status: 'OPEN' },
      { id: 2, status: 'SCHEDULED' },
    ]),
  )

  expect(giveaways.loaded('7')).toBe(false)
  expect(giveaways.list('7')).toEqual([])
  await giveaways.load('7')

  expect(giveaways.loaded(7)).toBe(true)
  expect(giveaways.find('7', '2')).toEqual({ id: 2, status: 'SCHEDULED' })
  expect(giveaways.find('7', '3')).toBeNull()
})

test('질문 화면에서 읽은 묶음으로 대시보드의 답변 대기·중 요약도 바뀐다', async () => {
  const questions = useHostQuestionsStore()
  fetch
    .mockReturnValueOnce(
      reply(200, [
        { groupId: 1, status: 'OPEN' },
        { groupId: 2, status: 'ANSWERED' },
      ]),
    )
    .mockReturnValueOnce(reply(200, []))
    .mockReturnValueOnce(reply(200, []))
    .mockReturnValueOnce(reply(200, [{ groupId: 3, status: 'ANSWERING' }]))

  await questions.load('7')
  expect(questions.groupsOf('7')).toHaveLength(2)
  expect(questions.activeOf('7').map((group) => group.groupId)).toEqual([1])

  await questions.loadActive('7')
  expect(fetch.mock.calls[3][0]).toBe(
    '/api/events/7/question-groups?status=OPEN,ANSWERING',
  )
  expect(questions.activeOf('7').map((group) => group.groupId)).toEqual([3])
})

test('쿠폰 재고는 경품별로 보관하고 읽기 전에는 빈 재고다', async () => {
  const coupons = useCouponsStore()
  fetch.mockReturnValueOnce(
    reply(200, {
      availableCount: 1,
      coupons: [{ id: 4, status: 'AVAILABLE' }],
    }),
  )

  expect(coupons.stock('3')).toEqual({ availableCount: 0, coupons: [] })
  await coupons.load('3')
  expect(coupons.stock(3).availableCount).toBe(1)
})

test('행사를 만들면 참여 코드를 기억하고, 새로 연 앱은 브라우저 보관분에서 꺼낸다', async () => {
  const saved = new Map()
  vi.stubGlobal('localStorage', {
    getItem: (key) => saved.get(key) ?? null,
    setItem: (key, value) => saved.set(key, value),
  })
  const store = useHostEventStore()
  fetch
    .mockReturnValueOnce(reply(200, { token: 't' }))
    .mockReturnValueOnce(reply(201, { id: 12, joinCode: 'KJ7Q29XA' }))

  await store.create('행사')
  expect(store.joinCode('12')).toBe('KJ7Q29XA')

  setActivePinia(createPinia())
  expect(useHostEventStore().joinCode(12)).toBe('KJ7Q29XA')
  expect(useHostEventStore().joinCode(13)).toBeNull()
})
