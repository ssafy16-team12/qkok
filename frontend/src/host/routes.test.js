import { afterEach, beforeEach, expect, test, vi } from 'vitest'
import { createMemoryHistory } from 'vue-router'

import { session } from '../auth/session.js'
import { createAppRouter } from '../router.js'

function meReplies(status, body) {
  fetch.mockReturnValue(
    Promise.resolve(new Response(JSON.stringify(body), { status })),
  )
}

beforeEach(() => {
  session.user = null
  session.checked = false
  vi.stubGlobal('fetch', vi.fn())
  vi.stubGlobal('sessionStorage', {
    getItem: () => null,
    setItem: () => {},
    removeItem: () => {},
  })
})

afterEach(() => {
  vi.unstubAllGlobals()
})

test('로그인하지 않으면 호스트 화면 대신 로그인 화면으로 보내고 돌아올 주소를 남긴다', async () => {
  meReplies(401, { code: 'UNAUTHENTICATED', message: 'x' })
  const router = createAppRouter(createMemoryHistory())

  await router.push('/host/events/12/giveaways')

  expect(router.currentRoute.value.name).toBe('login')
  expect(router.currentRoute.value.query.next).toBe('/host/events/12/giveaways')
})

test('호스트 화면 경로는 행사와 경품 ID를 문자열 props로 넘긴다', async () => {
  meReplies(200, { id: 1, nickname: '민지', provider: 'GOOGLE' })
  const router = createAppRouter(createMemoryHistory())

  await router.push('/host/events/12/giveaways/7/coupons')

  expect(router.currentRoute.value.name).toBe('host-coupons')
  expect(router.currentRoute.value.params).toEqual({
    eventId: '12',
    giveawayId: '7',
  })
})

test('숫자가 아닌 행사 ID는 홈으로 보낸다', async () => {
  meReplies(200, { id: 1, nickname: '민지', provider: 'GOOGLE' })
  const router = createAppRouter(createMemoryHistory())

  await router.push('/host/events/abc')

  expect(router.currentRoute.value.name).toBe('home')
})
