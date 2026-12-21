// 채팅 WebSocket(STOMP) 연결 공통 모듈(SPEC 8.3). 참여자와 호스트 화면이 함께 쓴다.
import { Client } from '@stomp/stompjs'

import { CSRF_HEADER, getCsrfToken } from '../api/http.js'

const SESSION_CLOSED = 4401
const PERSONAL_QUEUE = '/user/queue/events'

export function chatSocketUrl(location = window.location) {
  const scheme = location.protocol === 'https:' ? 'wss' : 'ws'
  return `${scheme}://${location.host}/ws`
}

/**
 * 연결 하나에 방 구독 여러 개와 개인 응답 채널 하나를 둔다.
 * - 재연결 때 CSRF 토큰을 새로 받아 CONNECT 헤더로 보낸다.
 * - 4401(로그아웃, 만료)이면 자동 재연결을 멈추고 onSessionClosed를 부른다.
 * - STOMP ERROR(권한 거절)이면 재연결하지 않고 onError를 부른다.
 */
export function createChatConnection({
  onPersonal = () => {},
  onSessionClosed = () => {},
  onError = () => {},
  onStateChange = () => {},
  url = chatSocketUrl(),
} = {}) {
  const rooms = new Map()
  let stopped = false

  const client = new Client({
    brokerURL: url,
    heartbeatIncoming: 10000,
    heartbeatOutgoing: 10000,
    // 여러 화면이 한꺼번에 재연결하지 않도록 1.5~3초 사이로 흩는다.
    reconnectDelay: 1500 + Math.floor(Math.random() * 1500),
    beforeConnect: async (stomp) => {
      stomp.connectHeaders = {
        [CSRF_HEADER]: await getCsrfToken({ refresh: true }),
      }
    },
  })

  client.onConnect = () => {
    client.subscribe(PERSONAL_QUEUE, (frame) =>
      onPersonal(JSON.parse(frame.body)),
    )
    for (const [roomId, room] of rooms) {
      room.subscription = subscribe(roomId, room.handler)
    }
    onStateChange('connected')
  }
  client.onWebSocketClose = (event) => {
    if (event.code === SESSION_CLOSED) {
      stop()
      onSessionClosed(event.reason)
      return
    }
    if (!stopped) {
      onStateChange('reconnecting')
    }
  }
  client.onStompError = (frame) => {
    stop()
    onError(frame.headers.message ?? 'ERROR')
  }

  function subscribe(roomId, handler) {
    return client.subscribe(`/topic/events/${roomId}`, (frame) =>
      handler(JSON.parse(frame.body)),
    )
  }

  function stop() {
    stopped = true
    client.deactivate()
    onStateChange('closed')
  }

  return {
    connect() {
      stopped = false
      client.activate()
    },
    disconnect: stop,
    /** 입장 API가 성공한 뒤에 구독한다. 반환한 함수로 구독을 끝낸다. */
    subscribeRoom(roomId, handler) {
      const room = { handler, subscription: null }
      rooms.set(roomId, room)
      if (client.connected) {
        room.subscription = subscribe(roomId, handler)
      }
      return () => {
        room.subscription?.unsubscribe()
        rooms.delete(roomId)
      }
    },
    /** 보낸 채팅의 clientMsgId를 돌려준다. 응답은 onPersonal로 CHAT_ACCEPTED, CHAT_REJECTED가 온다. */
    sendChat(roomId, text, clientMsgId = crypto.randomUUID()) {
      client.publish({
        destination: `/app/events/${roomId}/chat`,
        body: JSON.stringify({ clientMsgId, text }),
      })
      return clientMsgId
    },
  }
}
