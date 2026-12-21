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
 * - 재연결 때 CSRF 토큰을 새로 받아 CONNECT 헤더로 보낸다. 받지 못하면 연결을 멈추고 onError를 부른다.
 * - 4401(로그아웃, 만료)이면 자동 재연결을 멈추고 onSessionClosed를 부른다.
 * - STOMP ERROR(권한 거절)이면 재연결하지 않고 onError를 부른다.
 * - 멈춘 뒤에는 connect()로 다시 시작할 수 있다.
 */
export function createChatConnection({
  onPersonal = () => {},
  onSessionClosed = () => {},
  onError = () => {},
  onStateChange = () => {},
  url = chatSocketUrl(),
} = {}) {
  const rooms = new Map()
  let stopped = true

  const client = new Client({
    brokerURL: url,
    heartbeatIncoming: 10000,
    heartbeatOutgoing: 10000,
    // 여러 화면이 한꺼번에 재연결하지 않도록 1.5~3초 사이로 흩는다.
    reconnectDelay: 1500 + Math.floor(Math.random() * 1500),
    beforeConnect: async (stomp) => {
      try {
        stomp.connectHeaders = {
          [CSRF_HEADER]: await getCsrfToken({ refresh: true }),
        }
      } catch (error) {
        // 그대로 두면 라이브러리가 연결도 재시도도 하지 않는 상태에 멈춘다.
        await stop()
        onError('CSRF_UNAVAILABLE', error)
      }
    },
  })

  client.onConnect = () => {
    client.subscribe(PERSONAL_QUEUE, (frame) => {
      if (!stopped) {
        onPersonal(JSON.parse(frame.body))
      }
    })
    for (const [roomId, room] of rooms) {
      room.subscription = subscribe(roomId, room)
    }
    onStateChange('connected')
  }
  client.onWebSocketClose = async (event) => {
    if (event.code === SESSION_CLOSED) {
      await stop()
      onSessionClosed(event.reason)
      return
    }
    if (!stopped) {
      onStateChange('reconnecting')
    }
  }
  client.onStompError = async (frame) => {
    await stop()
    onError(frame.headers.message ?? 'ERROR')
  }

  function subscribe(roomId, room) {
    return client.subscribe(`/topic/events/${roomId}`, (frame) => {
      if (!stopped && rooms.get(roomId) === room) {
        room.handler(JSON.parse(frame.body))
      }
    })
  }

  async function stop() {
    if (stopped) {
      return
    }
    stopped = true
    await client.deactivate()
    onStateChange('closed')
  }

  return {
    connect() {
      if (!stopped) {
        return
      }
      stopped = false
      client.activate()
    },
    /** 연결이 실제로 닫힌 뒤 끝나는 Promise를 돌려준다. 그 뒤로는 메시지 처리기를 부르지 않는다. */
    disconnect: stop,
    /**
     * 입장 API가 성공한 뒤에 구독한다. 반환한 함수로 구독을 끝낸다.
     * 같은 방을 다시 구독하면 이전 구독을 끝내고 새 처리기로 바꾼다.
     */
    subscribeRoom(roomId, handler) {
      rooms.get(roomId)?.subscription?.unsubscribe()
      const room = { handler, subscription: null }
      rooms.set(roomId, room)
      if (client.connected) {
        room.subscription = subscribe(roomId, room)
      }
      return () => {
        if (rooms.get(roomId) !== room) {
          return
        }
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
