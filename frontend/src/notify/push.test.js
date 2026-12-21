import { afterEach, beforeEach, expect, test, vi } from 'vitest'

import { clearCsrfToken } from '../api/http.js'
import { PUSH_STATE, base64UrlToBytes, enablePush, pushState } from './push.js'

beforeEach(() => {
  clearCsrfToken()
  vi.stubGlobal('fetch', vi.fn())
})

afterEach(() => {
  vi.unstubAllGlobals()
})

function browser({
  permission = 'default',
  subscription = null,
  userAgent = '',
} = {}) {
  const pushManager = {
    getSubscription: vi.fn(async () => subscription),
    subscribe: vi.fn(async () => ({
      toJSON: () => ({
        endpoint: 'https://push/1',
        keys: { p256dh: 'p', auth: 'a' },
      }),
    })),
  }
  const registration = { pushManager }
  return {
    pushManager,
    navigator: {
      userAgent,
      serviceWorker: {
        getRegistration: vi.fn(async () => registration),
        register: vi.fn(async () => registration),
        ready: Promise.resolve(registration),
      },
    },
    PushManager: function PushManager() {},
    Notification: {
      permission,
      requestPermission: vi.fn(async () => 'granted'),
    },
  }
}

test('아이폰에서 홈 화면 앱이 아니면 홈 화면 추가 안내 상태다', async () => {
  const env = {
    navigator: { userAgent: 'iPhone OS 17_0' },
    matchMedia: () => ({ matches: false }),
  }

  expect(await pushState(env)).toBe(PUSH_STATE.IOS_NEEDS_HOME)
})

const subscribed = {
  toJSON: () => ({
    endpoint: 'https://push/1',
    keys: { p256dh: 'p', auth: 'a' },
  }),
}

test('거부했으면 차단, 구독이 없으면 꺼짐이다', async () => {
  expect(await pushState(browser({ permission: 'denied' }))).toBe(
    PUSH_STATE.DENIED,
  )
  expect(await pushState(browser())).toBe(PUSH_STATE.OFF)
})

test('브라우저 구독이 있으면 서버에 다시 등록하고 성공해야 켜짐이다', async () => {
  fetch
    .mockReturnValueOnce(
      Promise.resolve(new Response(JSON.stringify({ token: 't' }))),
    )
    .mockReturnValueOnce(Promise.resolve(new Response(null, { status: 204 })))

  expect(
    await pushState(
      browser({ permission: 'granted', subscription: subscribed }),
    ),
  ).toBe(PUSH_STATE.ON)
  const [path, init] = fetch.mock.calls[1]
  expect(path).toBe('/api/push/subscriptions')
  expect(JSON.parse(init.body).endpoint).toBe('https://push/1')
})

test('브라우저 구독이 있어도 서버 등록에 실패하면 다시 켤 수 있게 꺼짐이다', async () => {
  fetch
    .mockReturnValueOnce(
      Promise.resolve(new Response(JSON.stringify({ token: 't' }))),
    )
    .mockReturnValueOnce(Promise.resolve(new Response(null, { status: 500 })))

  expect(
    await pushState(
      browser({ permission: 'granted', subscription: subscribed }),
    ),
  ).toBe(PUSH_STATE.OFF)
})

test('켜기는 공개키로 구독하고 서버에 endpoint와 keys를 저장한다', async () => {
  const reply = (body) => Promise.resolve(new Response(JSON.stringify(body)))
  fetch
    .mockReturnValueOnce(reply({ publicKey: 'AQID' }))
    .mockReturnValueOnce(reply({ token: 't' }))
    .mockReturnValueOnce(Promise.resolve(new Response(null, { status: 204 })))
  const env = browser()

  expect(await enablePush(env)).toBe(PUSH_STATE.ON)

  expect(
    env.pushManager.subscribe.mock.calls[0][0].applicationServerKey,
  ).toEqual(new Uint8Array([1, 2, 3]))
  const [path, init] = fetch.mock.calls[2]
  expect(path).toBe('/api/push/subscriptions')
  expect(JSON.parse(init.body)).toEqual({
    endpoint: 'https://push/1',
    keys: { p256dh: 'p', auth: 'a' },
  })
})

test('base64url 공개키를 바이트로 바꾼다', () => {
  expect(base64UrlToBytes('-_8')).toEqual(new Uint8Array([251, 255]))
})
