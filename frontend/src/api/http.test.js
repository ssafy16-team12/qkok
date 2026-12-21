import { afterEach, beforeEach, expect, test, vi } from 'vitest'

import { ApiError, api, clearCsrfToken, onUnauthenticated } from './http.js'

function reply(status, body) {
  return Promise.resolve(
    new Response(body === undefined ? null : JSON.stringify(body), { status }),
  )
}

beforeEach(() => {
  clearCsrfToken()
  vi.stubGlobal('fetch', vi.fn())
})

afterEach(() => {
  vi.unstubAllGlobals()
  onUnauthenticated(() => {})
})

test('변경 요청에는 /api/csrf로 받은 토큰을 붙이고 조회 요청에는 붙이지 않는다', async () => {
  fetch
    .mockReturnValueOnce(
      reply(200, { headerName: 'X-XSRF-TOKEN', token: 't1' }),
    )
    .mockReturnValueOnce(reply(200, { ok: true }))
    .mockReturnValueOnce(reply(200, { id: 1 }))

  await api.post('/api/events/1/join')
  await api.get('/api/me')

  expect(fetch.mock.calls[1][1].headers['X-XSRF-TOKEN']).toBe('t1')
  expect(fetch.mock.calls[2][1].headers['X-XSRF-TOKEN']).toBeUndefined()
})

test('변경 요청이 403이면 토큰을 새로 받아 한 번만 다시 보낸다', async () => {
  fetch
    .mockReturnValueOnce(reply(200, { token: 'old' }))
    .mockReturnValueOnce(reply(403, { code: 'FORBIDDEN', message: 'x' }))
    .mockReturnValueOnce(reply(200, { token: 'new' }))
    .mockReturnValueOnce(reply(204))

  await expect(api.post('/api/logout')).resolves.toBeNull()
  expect(fetch.mock.calls[3][1].headers['X-XSRF-TOKEN']).toBe('new')
})

test('변경 요청이 연속으로 403이면 한 번만 다시 보내고 오류를 넘긴다', async () => {
  fetch
    .mockReturnValueOnce(reply(200, { token: 'a' }))
    .mockReturnValueOnce(reply(403, { code: 'FORBIDDEN', message: 'x' }))
    .mockReturnValueOnce(reply(200, { token: 'b' }))
    .mockReturnValueOnce(reply(403, { code: 'FORBIDDEN', message: 'x' }))

  await expect(api.post('/api/logout')).rejects.toMatchObject({ status: 403 })
  expect(fetch).toHaveBeenCalledTimes(4)
})

test('오류 응답의 code와 message를 ApiError로 넘기고 401이면 로그인 처리기를 부른다', async () => {
  const unauthenticated = vi.fn()
  onUnauthenticated(unauthenticated)
  fetch.mockReturnValueOnce(
    reply(401, { code: 'UNAUTHENTICATED', message: '로그인이 필요해요' }),
  )

  const error = await api.get('/api/me').catch((failure) => failure)

  expect(error).toBeInstanceOf(ApiError)
  expect(error).toMatchObject({ status: 401, code: 'UNAUTHENTICATED' })
  expect(unauthenticated).toHaveBeenCalledOnce()
})
