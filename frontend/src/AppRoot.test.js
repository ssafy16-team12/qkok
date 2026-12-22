// @vitest-environment jsdom
import { createPinia } from 'pinia'
import { afterEach, beforeEach, expect, test, vi } from 'vitest'
import { createApp, nextTick } from 'vue'
import { createMemoryHistory } from 'vue-router'

import AppRoot from './AppRoot.vue'
import { api } from './api/http.js'
import { createChatConnection } from './chat/connection.js'
import { createAppRouter } from './router.js'
import { useSessionStore } from './stores/session.js'

vi.mock('./chat/connection.js', () => ({ createChatConnection: vi.fn() }))

let app, root, router, session, receive, disconnect
const room = '/events/7'
const notices = { name: 'notifications', query: { from: room } }

beforeEach(() => {
  vi.stubGlobal(
    'ResizeObserver',
    class {
      observe(element) {
        element.scrollTo = vi.fn()
      }
      disconnect() {}
    },
  )
  vi.spyOn(api, 'get').mockImplementation(async (path) => {
    if (path === '/api/me/notifications') return { items: [] }
    if (path.startsWith('/api/me/wins')) return []
    return { status: 'LIVE', title: '시연', activeGiveaways: [] }
  })
  disconnect = vi.fn()
  createChatConnection
    .mockReset()
    .mockImplementation(({ onPersonal, onStateChange }) => ({
      subscribeRoom(roomId, handler) {
        receive = handler
        onStateChange('connected')
        onPersonal({ type: 'ROOM_JOINED', roomId, fromSeq: 4 })
      },
      connect: vi.fn(),
      disconnect,
    }))
  root = document.createElement('div')
  app = createApp(AppRoot).use(createPinia())
  session = useSessionStore()
  session.checked = true
  session.user = { id: 1 }
  router = createAppRouter(createMemoryHistory())
  app.use(router).mount(root)
})

afterEach(() => {
  app.unmount()
  vi.restoreAllMocks()
  vi.unstubAllGlobals()
})

async function enter(path = room) {
  await router.push(path)
  await vi.waitFor(() =>
    expect(root.querySelector('#chat-input:enabled')).toBeTruthy(),
  )
}

function batch(...seqs) {
  receive({
    type: 'CHAT_BATCH',
    items: seqs.map((seq) => ({ seq, userId: 2, text: `대화 ${seq}` })),
  })
}

test('알림을 보는 동안에도 기존 구독으로 받고 돌아오면 이전 대화와 새 채팅이 한 번씩 보인다', async () => {
  await enter()
  batch(4, 5)
  await nextTick()
  const input = root.querySelector('#chat-input')
  input.value = '작성 중'
  input.dispatchEvent(new Event('input'))
  root.querySelector('.bell').click()
  await vi.waitFor(() => expect(root.querySelector('.notices')).toBeTruthy())
  expect(disconnect).not.toHaveBeenCalled()

  batch(5, 6)
  root.querySelector('[aria-label="뒤로"]').click()
  await vi.waitFor(() =>
    expect(root.querySelector('#chat-input:enabled')).toBeTruthy(),
  )
  expect(createChatConnection).toHaveBeenCalledOnce()
  expect(root.querySelector('#chat-input').value).toBe('작성 중')
  expect(
    [...root.querySelectorAll('.chat__text')].map((el) => el.textContent),
  ).toEqual(['대화 5', '대화 6'])
})

test('알림 주소만으로 방을 열지 않고, 다른 행사에서는 이전 채팅을 버린다', async () => {
  await router.push(notices)
  expect(createChatConnection).not.toHaveBeenCalled()
  await enter()
  batch(5)
  await router.push(notices)
  await enter('/events/8')
  expect(disconnect).toHaveBeenCalledOnce()
  expect(createChatConnection).toHaveBeenCalledTimes(2)
  expect(root.querySelector('.chat__item')).toBeNull()
})

test('방을 떠났다가 재입장하면 새 구독 이전의 채팅을 다시 보여주지 않는다', async () => {
  await enter()
  batch(5)
  await router.push('/')
  expect(disconnect).toHaveBeenCalledOnce()
  await enter()
  expect(createChatConnection).toHaveBeenCalledTimes(2)
  expect(root.querySelector('.chat__item')).toBeNull()
})

test('알림을 보는 동안 행사가 끝나면 연결을 닫고 복귀 시 종료 화면을 표시한다', async () => {
  await enter()
  await router.push(notices)
  receive({ type: 'EVENT_ENDED' })
  await nextTick()
  expect(disconnect).toHaveBeenCalledOnce()
  await router.push(room)
  expect(root.textContent).toContain('행사가 끝났어요')
  expect(createChatConnection).toHaveBeenCalledOnce()
})

test('알림에서 세션이 만료되면 이전 계정의 방을 보관하지 않는다', async () => {
  await enter()
  batch(5)
  await router.push(notices)
  session.expire()
  await nextTick()
  expect(disconnect).toHaveBeenCalledOnce()
  session.user = { id: 2 }
  await enter()
  expect(createChatConnection).toHaveBeenCalledTimes(2)
  expect(root.querySelector('.chat__item')).toBeNull()
})
