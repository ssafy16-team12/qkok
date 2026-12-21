import { afterEach, beforeEach, expect, test, vi } from 'vitest'

import { clearCsrfToken } from '../api/http.js'
import {
  logout,
  safePath,
  session,
  startLogin,
  takeNextPath,
} from './session.js'

function memoryStorage() {
  const values = new Map()
  return {
    getItem: (key) => values.get(key) ?? null,
    setItem: (key, value) => values.set(key, value),
    removeItem: (key) => values.delete(key),
  }
}

beforeEach(() => {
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

  await logout()

  expect(fetch).toHaveBeenCalledTimes(3)
  expect(session.user).toBeNull()
})
