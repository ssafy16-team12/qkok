import { createPinia, setActivePinia } from 'pinia'
import { afterEach, beforeEach, expect, test, vi } from 'vitest'

import { ApiError, clearCsrfToken } from '../api/http.js'
import { useHostEventStore } from '../stores/hostEvent.js'
import { useNotificationsStore } from '../stores/notifications.js'
import { useSessionStore } from '../stores/session.js'
import { useThemeStore } from '../stores/theme.js'
import { useWinsStore } from '../stores/wins.js'
import {
  safePath,
  startLogin,
  takeNextPath,
  unconfirmedWithdrawalRoute,
  validNickname,
} from './session.js'

function memoryStorage() {
  const values = new Map()
  return {
    getItem: (key) => values.get(key) ?? null,
    setItem: (key, value) => values.set(key, value),
    removeItem: (key) => values.delete(key),
  }
}

let session

beforeEach(() => {
  setActivePinia(createPinia())
  session = useSessionStore()
  clearCsrfToken()
  vi.stubGlobal('sessionStorage', memoryStorage())
  vi.stubGlobal('fetch', vi.fn())
})

afterEach(() => {
  vi.unstubAllGlobals()
})

test('로그인 전에 돌아갈 화면을 저장하고 한 번만 꺼낸다', () => {
  const location = { assign: vi.fn() }

  startLogin('/join/KJ7Q29XA', location)

  expect(location.assign).toHaveBeenCalledWith('/oauth2/authorization/google')
  expect(takeNextPath()).toBe('/join/KJ7Q29XA')
  expect(takeNextPath()).toBeNull()
})

test('로그인 실패 뒤 돌아갈 화면 없이 다시 시도하면 처음 저장한 화면을 지킨다', () => {
  const location = { assign: vi.fn() }

  startLogin('/host/events/7', location)
  startLogin(undefined, location)

  expect(takeNextPath()).toBe('/host/events/7')
})

test('다른 사이트로 가는 주소는 돌아갈 화면으로 받지 않는다', () => {
  expect(safePath('//evil.example')).toBe('/')
  expect(safePath('/\\evil.example')).toBe('/')
  expect(safePath('https://evil.example')).toBe('/')
  expect(safePath('/events/3')).toBe('/events/3')
})

test('로그아웃이 503이면 다시 보내고 성공하면 로그인 상태를 지운다', async () => {
  session.user = { id: 1, nickname: '민지' }
  const reply = (status, body) =>
    Promise.resolve(
      new Response(body ? JSON.stringify(body) : null, { status }),
    )
  fetch
    .mockReturnValueOnce(reply(200, { token: 't' }))
    .mockReturnValueOnce(
      reply(503, { code: 'LOGOUT_UNAVAILABLE', message: 'x' }),
    )
    .mockReturnValueOnce(reply(204))

  await session.logout()

  expect(fetch).toHaveBeenCalledTimes(3)
  expect(session.user).toBeNull()
})

test('로그아웃 응답이 유실되면 같은 CSRF 값으로 다시 보낸다', async () => {
  session.user = { id: 1, nickname: '민지' }
  fetch
    .mockReturnValueOnce(
      Promise.resolve(new Response(JSON.stringify({ token: 't' }))),
    )
    .mockRejectedValueOnce(new TypeError('network'))
    .mockReturnValueOnce(Promise.resolve(new Response(null, { status: 204 })))

  await session.logout()

  expect(fetch.mock.calls[2][1].headers['X-XSRF-TOKEN']).toBe('t')
  expect(session.user).toBeNull()
})

const reply = (status, body) =>
  Promise.resolve(new Response(body ? JSON.stringify(body) : null, { status }))

test('닉네임은 앞뒤 공백을 뺀 2~20자만 받고 이모지는 한 글자로 센다', () => {
  expect(validNickname('  가  ')).toBe(false)
  expect(validNickname('가나')).toBe(true)
  expect(validNickname('가'.repeat(20))).toBe(true)
  expect(validNickname('가'.repeat(21))).toBe(false)
  expect(validNickname('😀'.repeat(20))).toBe(true)
})

test('닉네임을 수정하면 공백을 뺀 값을 보내고 로그인 상태에 반영한다', async () => {
  session.user = { id: 1, nickname: '민지', provider: 'google' }
  fetch
    .mockReturnValueOnce(reply(200, { token: 't' }))
    .mockReturnValueOnce(reply(200, { id: 1, nickname: '새 이름' }))

  await session.updateNickname('  새 이름 ')

  const [path, init] = fetch.mock.calls[1]
  expect(path).toBe('/api/me')
  expect(init.method).toBe('PATCH')
  expect(JSON.parse(init.body)).toEqual({ nickname: '새 이름' })
  expect(session.user).toEqual({
    id: 1,
    nickname: '새 이름',
    provider: 'google',
  })
})

test('탈퇴 종료 확인이 503이면 다시 보내고 성공하면 로그인 상태를 지운다', async () => {
  session.user = { id: 1, nickname: '민지' }
  fetch
    .mockReturnValueOnce(reply(200, { token: 't' }))
    .mockReturnValueOnce(
      reply(503, { code: 'LOGOUT_UNAVAILABLE', message: 'x' }),
    )
    .mockReturnValueOnce(reply(204))

  await session.withdraw()

  expect(fetch.mock.calls[1][1].method).toBe('DELETE')
  expect(fetch).toHaveBeenCalledTimes(3)
  expect(session.user).toBeNull()
})

test('진행 중인 행사의 호스트면 탈퇴하지 않고 로그인 상태를 지킨다', async () => {
  session.user = { id: 1, nickname: '민지' }
  fetch
    .mockReturnValueOnce(reply(200, { token: 't' }))
    .mockReturnValueOnce(
      reply(409, { code: 'ACTIVE_HOSTED_EVENT', message: '행사가 있어요' }),
    )

  await expect(session.withdraw()).rejects.toMatchObject({
    code: 'ACTIVE_HOSTED_EVENT',
  })
  expect(fetch).toHaveBeenCalledTimes(2)
  expect(session.user).toEqual({ id: 1, nickname: '민지' })
})

test('첫 탈퇴 요청이 401이면 탈퇴로 보지 않는다', async () => {
  session.user = { id: 1, nickname: '민지' }
  fetch
    .mockReturnValueOnce(reply(200, { token: 't' }))
    .mockReturnValueOnce(reply(401, { code: 'UNAUTHENTICATED', message: 'x' }))

  await expect(session.withdraw()).rejects.toMatchObject({ status: 401 })
  expect(fetch).toHaveBeenCalledTimes(2)
})

test('탈퇴가 커밋된 뒤(LOGOUT_UNAVAILABLE) 재시도가 401이면 이미 끝난 것이다', async () => {
  session.user = { id: 1, nickname: '민지' }
  fetch
    .mockReturnValueOnce(reply(200, { token: 't' }))
    .mockReturnValueOnce(
      reply(503, { code: 'LOGOUT_UNAVAILABLE', message: 'x' }),
    )
    .mockReturnValueOnce(reply(401, { code: 'UNAUTHENTICATED', message: 'x' }))

  await session.withdraw()

  expect(session.user).toBeNull()
})

test('탈퇴 전 실패(인증 확인 503, 응답 유실) 뒤 재시도의 401은 완료로 보지 않는다', async () => {
  for (const firstFailure of [
    () => reply(503, { code: 'AUTH_UNAVAILABLE', message: 'x' }),
    () => Promise.reject(new TypeError('Failed to fetch')),
  ]) {
    clearCsrfToken()
    fetch.mockReset()
    session.user = { id: 1, nickname: '민지' }
    fetch
      .mockReturnValueOnce(reply(200, { token: 't' }))
      .mockReturnValueOnce(firstFailure())
      .mockReturnValueOnce(
        reply(401, { code: 'UNAUTHENTICATED', message: 'x' }),
      )

    await expect(session.withdraw()).rejects.toMatchObject({
      code: 'WITHDRAWAL_UNCONFIRMED',
    })
    expect(fetch).toHaveBeenCalledTimes(3)
  }
})

test('탈퇴를 확인하지 못했으면 로그인 화면에 안내를 넘기고 다시 로그인하면 마이페이지로 돌아온다', async () => {
  session.user = { id: 1, nickname: '민지' }
  fetch
    .mockReturnValueOnce(reply(200, { token: 't' }))
    .mockReturnValueOnce(reply(503, { code: 'AUTH_UNAVAILABLE', message: 'x' }))
    .mockReturnValueOnce(reply(401, { code: 'UNAUTHENTICATED', message: 'x' }))

  const failure = await session.withdraw().catch((error) => error)

  expect(unconfirmedWithdrawalRoute(failure)).toEqual({
    name: 'login',
    query: { withdrawal: 'unconfirmed', next: '/me' },
  })
  expect(
    unconfirmedWithdrawalRoute(new ApiError(409, 'ACTIVE_HOSTED_EVENT', 'x')),
  ).toBeNull()
})

test('로그아웃하면 이전 계정의 당첨·알림·호스트 데이터를 비운다', async () => {
  const wins = useWinsStore()
  const notifications = useNotificationsStore()
  const hostEvents = useHostEventStore()
  const theme = useThemeStore()
  session.user = { id: 1, nickname: '민지' }
  wins.all = [{ winnerId: 5 }]
  notifications.items = [{ id: 3 }]
  hostEvents.events = { 7: { event: { id: 7 }, problem: '' } }
  theme.preference = 'light'
  fetch
    .mockReturnValueOnce(reply(200, { token: 't' }))
    .mockReturnValueOnce(reply(204))

  await session.logout()

  expect(session.user).toBeNull()
  expect(wins.all).toBeNull()
  expect(notifications.items).toEqual([])
  expect(hostEvents.events).toEqual({})
  expect(theme.preference).toBe('light')
})

test('다른 요청의 401이나 채팅 세션 만료로 로그인이 풀려도 계정 데이터를 비운다', () => {
  const wins = useWinsStore()
  for (const end of [() => session.signedOut(), () => session.expire()]) {
    session.user = { id: 1, nickname: '민지' }
    wins.byEvent = { 7: [{ winnerId: 5 }] }

    end()

    expect(session.user).toBeNull()
    expect(wins.byEvent).toEqual({})
  }
})
