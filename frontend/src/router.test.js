import { createPinia, setActivePinia } from 'pinia'
import { afterEach, beforeEach, expect, test, vi } from 'vitest'
import { createMemoryHistory } from 'vue-router'

import { createAppRouter } from './router.js'
import { useSessionStore } from './stores/session.js'

function meReplies(status, body) {
  fetch.mockReturnValue(
    Promise.resolve(new Response(JSON.stringify(body), { status })),
  )
}

let session

beforeEach(() => {
  setActivePinia(createPinia())
  session = useSessionStore()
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

test('로그인하지 않았으면 로그인이 필요한 화면 대신 로그인 화면으로 보낸다', async () => {
  meReplies(401, { code: 'UNAUTHENTICATED', message: 'x' })
  const router = createAppRouter(createMemoryHistory())

  await router.push('/')

  expect(router.currentRoute.value.name).toBe('login')
  expect(router.currentRoute.value.query.next).toBe('/')
})

test('로그인했으면 로그인 화면 대신 홈으로 보낸다', async () => {
  meReplies(200, { id: 1, nickname: '민지', provider: 'GOOGLE' })
  const router = createAppRouter(createMemoryHistory())

  await router.push('/login')

  expect(router.currentRoute.value.name).toBe('home')
  expect(session.user.nickname).toBe('민지')
})

test('Google 로그인 실패로 돌아오면 실패 안내가 있는 로그인 화면을 연다', async () => {
  const router = createAppRouter(createMemoryHistory())

  await router.push('/?login=failed')

  expect(router.currentRoute.value.name).toBe('login')
  expect(router.currentRoute.value.query.failed).toBe('1')
})

test('로그인 확인이 서버 장애로 실패하면 안내하고 다음 이동에서 다시 확인한다', async () => {
  meReplies(503, { code: 'UNAVAILABLE', message: 'x' })
  const router = createAppRouter(createMemoryHistory())

  await router.push('/')
  expect(router.currentRoute.value.query.unavailable).toBe('1')
  expect(session.checked).toBe(false)

  meReplies(200, { id: 1, nickname: '민지', provider: 'GOOGLE' })
  await router.push('/')
  expect(router.currentRoute.value.name).toBe('home')
})

test('호스트 대시보드가 쓰는 행사방 경로 계약(이름 room, eventId)으로 참여자 행사방 주소를 만든다', () => {
  const router = createAppRouter(createMemoryHistory())

  expect(router.resolve({ name: 'room', params: { eventId: 7 } }).path).toBe(
    '/events/7',
  )
  expect(router.resolve({ name: 'board', params: { eventId: 7 } }).path).toBe(
    '/events/7/board',
  )
})

test('채팅 연결이 로그인 만료로 끊겨 세션을 지우면 로그인 화면으로 갈 수 있다', async () => {
  meReplies(200, { id: 1, nickname: '민지', provider: 'GOOGLE' })
  const router = createAppRouter(createMemoryHistory())
  await router.push('/events/7')

  session.expire()
  await router.replace({ name: 'login', query: { next: '/events/7' } })

  expect(router.currentRoute.value.name).toBe('login')
  expect(router.currentRoute.value.query.next).toBe('/events/7')
})
