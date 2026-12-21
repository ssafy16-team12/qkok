import { afterEach, beforeEach, expect, test, vi } from 'vitest'

const stomp = vi.hoisted(() => ({ instance: null }))

vi.mock('@stomp/stompjs', () => ({
  Client: class {
    constructor(config) {
      Object.assign(this, config)
      this.connected = false
      this.active = false
      this.subscriptions = []
      this.deactivate = vi.fn(async () => {
        this.active = false
        this.connected = false
      })
      stomp.instance = this
    }
    activate() {
      this.active = true
    }
    subscribe(destination, callback) {
      const subscription = { destination, callback, unsubscribe: vi.fn() }
      this.subscriptions.push(subscription)
      return subscription
    }
  },
}))

const { createChatConnection } = await import('./connection.js')
const { clearCsrfToken } = await import('../api/http.js')

beforeEach(() => {
  clearCsrfToken()
  vi.stubGlobal('fetch', vi.fn())
})

afterEach(() => {
  vi.unstubAllGlobals()
})

function connected(client) {
  client.connected = true
  client.onConnect()
}

test('CSRF 토큰을 받지 못하면 연결을 멈추고 오류를 알린다', async () => {
  fetch.mockRejectedValue(new TypeError('network'))
  const onError = vi.fn()
  const connection = createChatConnection({ onError, url: 'ws://x/ws' })
  connection.connect()

  await stomp.instance.beforeConnect(stomp.instance)

  expect(stomp.instance.deactivate).toHaveBeenCalled()
  expect(onError).toHaveBeenCalledWith(
    'CSRF_UNAVAILABLE',
    expect.any(TypeError),
  )
})

test('4401로 끊기면 다시 연결하지 않고 세션 종료를 알린다', async () => {
  const onSessionClosed = vi.fn()
  const states = []
  const connection = createChatConnection({
    onSessionClosed,
    onStateChange: (state) => states.push(state),
    url: 'ws://x/ws',
  })
  connection.connect()

  await stomp.instance.onWebSocketClose({ code: 4401, reason: 'LOGGED_OUT' })

  expect(stomp.instance.deactivate).toHaveBeenCalledOnce()
  expect(onSessionClosed).toHaveBeenCalledWith('LOGGED_OUT')
  expect(states).toEqual(['closed'])
})

test('같은 방을 다시 구독하면 먼저 받은 해제 함수가 새 구독을 지우지 않는다', () => {
  const connection = createChatConnection({ url: 'ws://x/ws' })
  connection.connect()
  const first = vi.fn()
  const second = vi.fn()

  const unsubscribeFirst = connection.subscribeRoom(7, first)
  connection.subscribeRoom(7, second)
  unsubscribeFirst()
  connected(stomp.instance)

  const room = stomp.instance.subscriptions.find(
    (s) => s.destination === '/topic/events/7',
  )
  room.callback({ body: '{"type":"CHAT_BATCH"}' })
  expect(second).toHaveBeenCalledWith({ type: 'CHAT_BATCH' })
  expect(first).not.toHaveBeenCalled()
})

test('개인 응답 채널을 방보다 먼저 구독하고 연결을 끊은 뒤에는 처리기를 부르지 않는다', async () => {
  const onPersonal = vi.fn()
  const connection = createChatConnection({ onPersonal, url: 'ws://x/ws' })
  connection.connect()
  connection.subscribeRoom(3, () => {})
  connected(stomp.instance)

  expect(stomp.instance.subscriptions.map((s) => s.destination)).toEqual([
    '/user/queue/events',
    '/topic/events/3',
  ])

  await connection.disconnect()
  stomp.instance.subscriptions[0].callback({ body: '{"type":"CHAT_ACCEPTED"}' })
  expect(onPersonal).not.toHaveBeenCalled()
})
