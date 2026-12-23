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
let wins, sendChat, role, showDialog
const room = '/events/7'
const notices = { name: 'notifications', query: { from: room } }

beforeEach(() => {
  // jsdom은 dialog.showModal을 제공하지 않는다.
  showDialog = vi.fn()
  Object.defineProperty(HTMLDialogElement.prototype, 'close', {
    value: vi.fn(),
    configurable: true,
  })
  Object.defineProperty(HTMLDialogElement.prototype, 'showModal', {
    value: showDialog,
    configurable: true,
  })
  wins = []
  role = 'PARTICIPANT'
  sendChat = vi.fn()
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
    if (path.startsWith('/api/me/questions?')) return []
    if (path.endsWith('/board')) return { giveaways: [] }
    if (path.startsWith('/api/me/wins')) return wins
    if (path === '/api/me/events') return []
    return { myRole: role, status: 'LIVE', title: '시연', activeGiveaways: [] }
  })
  disconnect = vi.fn()
  createChatConnection
    .mockReset()
    .mockImplementation(({ onPersonal, onStateChange }) => ({
      subscribeRoom(roomId, handler) {
        receive = handler
        onStateChange('connected')
        onPersonal?.({ type: 'ROOM_JOINED', roomId, fromSeq: 4 })
      },
      sendChat,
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
  root.remove()
  delete HTMLDialogElement.prototype.showModal
  delete HTMLDialogElement.prototype.close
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

async function follow(selector, name) {
  root.querySelector(selector).click()
  await vi.waitFor(() => expect(router.currentRoute.value.name).toBe(name))
  await nextTick()
}

test('내 질문과 경품 탭을 오가도 작성 중인 문장과 기존 구독을 유지한다', async () => {
  await enter(room + '?source=join')
  batch(5)
  const input = root.querySelector('#chat-input')
  input.value = '진행 시간은'
  input.dispatchEvent(new Event('input'))
  await follow('.bottom-nav a[href="/events/7/questions"]', 'my-questions')
  expect(disconnect).not.toHaveBeenCalled()
  batch(5, 6)
  await follow('.bottom-nav a[href="/events/7/board"]', 'board')
  batch(6, 7)
  await follow('.bottom-nav a[href="/events/7"]', 'room')
  expect(root.querySelector('#chat-input').value).toBe('진행 시간은')
  expect(
    [...root.querySelectorAll('.chat__text')].map((el) => el.textContent),
  ).toEqual(['대화 5', '대화 6', '대화 7'])
  expect(createChatConnection).toHaveBeenCalledOnce()
  expect(disconnect).not.toHaveBeenCalled()
})

test('위로 올려 읽다가 탭을 바꾸면 채팅 행의 이전 위치를 복원한다', async () => {
  document.body.append(root)
  await enter()
  batch(5, 6)
  await nextTick()
  const list = root.querySelector('.chat__list')
  // jsdom에는 레이아웃이 없으므로 첫 메시지가 위로 10px 가려진 상황을 재현한다.
  Object.defineProperty(list, 'scrollHeight', { value: 900 })
  list.scrollTop = 200
  list.dispatchEvent(new Event('scroll'))
  const row = list.firstElementChild
  vi.spyOn(row, 'getBoundingClientRect')
    .mockReturnValueOnce({ top: -10, bottom: 30 })
    .mockReturnValue({ top: 190, bottom: 230 })
  await router.push(room + '/questions')
  list.scrollTop = 0
  batch(7)
  await enter()
  expect(list.scrollTop).toBe(200)
})

test.each([
  ['ANSWER_STARTED', 'my-questions'],
  ['WON', 'my-wins'],
])(
  '알림에서 %s 상세 화면을 보고 돌아와도 같은 방으로 복귀한다',
  async (type, name) => {
    await enter()
    batch(5)
    api.get.mockResolvedValueOnce({
      items: [{ id: 1, type, eventId: 7, createdAt: new Date().toISOString() }],
    })
    await follow('.bell', 'notifications')
    await follow('.notices a.qk-row', name)
    batch(6)
    await follow('[aria-label="뒤로"]', 'room')
    expect(root.querySelectorAll('.chat__item')).toHaveLength(2)
    expect(createChatConnection).toHaveBeenCalledOnce()
    expect(disconnect).not.toHaveBeenCalled()
  },
)

test('상세 화면 직접 접근은 구독을 만들지 않고 다른 행사 탭으로 이동하면 이전 방을 닫는다', async () => {
  await router.push(room + '/board')
  await router.push(room + '/questions')
  expect(createChatConnection).not.toHaveBeenCalled()
  await enter()
  batch(5)
  await router.push(room + '/board')
  expect(disconnect).not.toHaveBeenCalled()
  await router.push('/events/8/questions')
  expect(disconnect).toHaveBeenCalledOnce()
  await enter()
  expect(root.querySelector('.chat__item')).toBeNull()
  expect(createChatConnection).toHaveBeenCalledTimes(2)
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

const firstWin = {
  winnerId: 9,
  winRank: 1,
  prizeName: '커피',
  eventTitle: '시연',
  status: 'ASSIGNED',
}
const draw = { type: 'GIVEAWAY_DRAWN', status: 'DRAWN', giveawayId: 1 }

test('첫 조회, 일시적인 조회 실패와 중복 추첨은 당첨 연출을 반복하지 않는다', async () => {
  wins = [firstWin]
  await enter()
  expect(showDialog).not.toHaveBeenCalled()
  api.get.mockRejectedValueOnce(new Error('조회 실패'))
  receive(draw)
  await nextTick()
  receive(draw)
  await new Promise((resolve) => setTimeout(resolve, 0))
  expect(showDialog).not.toHaveBeenCalled()
  wins = [firstWin, { ...firstWin, winnerId: 10, prizeName: '치킨' }]
  receive(draw)
  receive(draw)
  await vi.waitFor(() => expect(showDialog).toHaveBeenCalledOnce())
  const dialog = root.querySelector('dialog')
  expect(dialog.textContent).toContain('치킨')
  expect(dialog.querySelector('a').getAttribute('href')).toBe(
    '/me/wins?winnerId=10',
  )
  dialog.dispatchEvent(new Event('close'))
  await nextTick()
  expect(root.querySelector('dialog')).toBeNull()
})

test('알림에서 돌아오면 보관한 채팅방에 신규 당첨만 표시한다', async () => {
  await enter()
  await router.push(notices)
  wins = [{ ...firstWin, status: 'COUPON_PENDING' }]
  receive(draw)
  await new Promise((resolve) => setTimeout(resolve, 0))
  expect(showDialog).not.toHaveBeenCalled()
  await enter()
  await vi.waitFor(() => expect(showDialog).toHaveBeenCalledOnce())
  expect(root.querySelector('dialog a').textContent).toBe('당첨함 보기')
})

test('경품 탭에서 도착한 당첨은 채팅으로 돌아온 뒤 한 번만 표시한다', async () => {
  await enter()
  batch(5)
  await router.push(room + '/board')
  wins = [{ ...firstWin, status: 'COUPON_PENDING' }]
  receive(draw)
  await new Promise((resolve) => setTimeout(resolve, 0))
  expect(showDialog).not.toHaveBeenCalled()
  await follow('[aria-label="뒤로"]', 'room')
  await vi.waitFor(() => expect(showDialog).toHaveBeenCalledOnce())
  await follow('dialog a', 'my-wins')
  await follow('[aria-label="뒤로"]', 'room')
  expect(root.querySelector('dialog')).toBeNull()
  expect(showDialog).toHaveBeenCalledOnce()
  expect(root.querySelector('.chat__text').textContent).toBe('대화 5')
  expect(createChatConnection).toHaveBeenCalledOnce()
})

test('빠른 응모는 작성 중인 채팅을 지우지 않고 열린 경품에 일반 채팅 한 건을 보낸다', async () => {
  await enter()
  const input = root.querySelector('#chat-input')
  input.value = '작성 중'
  input.dispatchEvent(new Event('input'))
  expect(root.querySelector('.chat__form button[type="button"]')).toBeNull()
  receive({
    type: 'GIVEAWAY_ANNOUNCED',
    giveawayId: 1,
    giveawayType: 'RANDOM',
    status: 'OPEN',
    capacity: 2,
    prizeName: '커피',
  })
  await nextTick()
  root.querySelector('.chat__form button[type="button"]').click()
  expect(sendChat).toHaveBeenCalledWith(7, '저요!', expect.any(String))
  expect(input.value).toBe('작성 중')
})

test('호스트에게는 빠른 응모를 표시하지 않는다', async () => {
  role = 'HOST'
  await enter()
  receive({
    type: 'GIVEAWAY_ANNOUNCED',
    giveawayId: 1,
    giveawayType: 'RANDOM',
    status: 'OPEN',
    capacity: 2,
    prizeName: '커피',
  })
  await nextTick()
  expect(root.textContent).toContain('호스트의 채팅')
  expect(root.querySelector('.chat__form button[type="button"]')).toBeNull()
})

test('당첨함은 본인에게 배정된 쿠폰만 열고 주소에 임의로 넣은 번호는 무시한다', async () => {
  wins = [firstWin, { ...firstWin, winnerId: 10, status: 'COUPON_PENDING' }]
  for (const id of [11, 10, 9]) {
    await router.push('/me/wins?winnerId=' + id)
    await new Promise((resolve) => setTimeout(resolve, 0))
  }
  expect(
    api.get.mock.calls.filter(([path]) => path.endsWith('/coupon')),
  ).toEqual([['/api/me/wins/9/coupon']])
  expect(root.querySelector('[aria-label="뒤로"]').getAttribute('href')).toBe(
    '/',
  )
  expect(createChatConnection).not.toHaveBeenCalled()
})

test('알림에서 돌아올 때 현재 행사에서 새로 시작한 답변만 내 질문으로 연결한다', async () => {
  await enter()
  for (const eventId of [8, 7]) {
    api.get.mockResolvedValueOnce({
      items: [
        {
          id: 1,
          type: 'ANSWER_STARTED',
          eventId,
          createdAt: new Date().toISOString(),
        },
      ],
    })
    await router.push(notices)
    await vi.waitFor(() =>
      expect(root.querySelector('.notices__body')).toBeTruthy(),
    )
    await enter()
    expect(root.querySelector('.answer-notice')?.getAttribute('href')).toBe(
      eventId === 7 ? '/events/7/questions' : undefined,
    )
  }
})

test.each(['HOST', 'PARTICIPANT'])(
  '%s가 재연결하면 지난 채팅과 새 배치가 구분되어 한 번씩 보인다',
  async (myRole) => {
    role = myRole
    await enter()
    batch(5)
    const { onStateChange, onPersonal } = createChatConnection.mock.calls[0][0]
    onStateChange('reconnecting')
    onStateChange('connected')
    batch(6, 7)
    onPersonal({
      type: 'ROOM_JOINED',
      roomId: 7,
      fromSeq: 6,
      recent: [5, 6].map((seq) => ({ seq, userId: 2, text: `대화 ${seq}` })),
    })
    await nextTick()
    expect(
      [...root.querySelectorAll('.chat__list li')].map((el) =>
        el.textContent.trim(),
      ),
    ).toEqual(['대화 5', '대화 6', '여기까지 이전 채팅', '대화 7'])
  },
)

function hostInventory(cards) {
  api.get.mockImplementation(async (path) => {
    if (path === '/api/events/7')
      return { myRole: 'HOST', status: 'LIVE', title: '시연' }
    if (path === '/api/events/7/giveaways') return cards
    if (path === '/api/giveaways/8/coupons')
      return { availableCount: 0, coupons: [] }
    return []
  })
}

test('호스트는 진행과 쿠폰 재고를 각각 열고 상세에서 원래 목록으로 돌아간다', async () => {
  hostInventory([
    {
      id: 8,
      type: 'FIRST_COME',
      status: 'SCHEDULED',
      prizeName: '커피',
      capacity: 3,
      availableCoupons: 0,
    },
    {
      id: 9,
      type: 'RANDOM',
      status: 'OPEN',
      prizeName: '치킨',
      capacity: 1,
      availableCoupons: 1,
    },
    {
      id: 10,
      type: 'RANDOM',
      status: 'DRAWN',
      prizeName: '케이크',
      capacity: 2,
      availableCoupons: 2,
    },
  ])
  const base = '/host/events/7'
  await router.push(base)
  await vi.waitFor(() =>
    expect(root.querySelector('main a[href$="/coupons"]')).toBeTruthy(),
  )
  const link = (path) => root.querySelector(`main a[href="${base}/${path}"]`)
  expect(link('giveaways').textContent).toContain('선착순·추첨')
  expect(link('coupons').textContent).toContain('쿠폰 관리')
  link('coupons').click()
  await vi.waitFor(() =>
    expect(root.querySelector('.stock strong')?.textContent).toBe('1장'),
  )
  expect(root.textContent).not.toContain('응모 마감하고 추첨')
  expect(root.textContent).not.toContain('지금 시작')
  expect(api.get).not.toHaveBeenCalledWith('/api/giveaways/8/coupons')
  const back = () =>
    root.querySelector('.host-header__back').getAttribute('href')
  link('giveaways/8/coupons?from=coupons').click()
  await vi.waitFor(() =>
    expect(root.querySelector('#coupon-code')).toBeTruthy(),
  )
  expect(back()).toBe(base + '/coupons')
  await router.push(base + '/giveaways')
  await vi.waitFor(() =>
    expect(root.textContent).toContain('응모 마감하고 추첨'),
  )
  expect(root.textContent).toContain('지금 시작')
  link('giveaways/8/coupons').click()
  await vi.waitFor(() =>
    expect(root.querySelector('#coupon-code')).toBeTruthy(),
  )
  expect(back()).toBe(base + '/giveaways')
})

test('쿠폰 관리에서 진행 중인 선착순은 재고만 조회한다', async () => {
  hostInventory([
    {
      id: 8,
      type: 'FIRST_COME',
      status: 'OPEN',
      prizeName: '커피',
      capacity: 2,
      availableCoupons: 1,
      winnerCount: 1,
    },
  ])
  await router.push('/host/events/7/coupons')
  await vi.waitFor(() => expect(root.textContent).toContain('조회만 가능'))
  root.querySelector('.inventory a').click()
  await vi.waitFor(() =>
    expect(root.textContent).toContain('진행 중인 선착순에는'),
  )
  expect(root.querySelector('input[type="file"], .coupons__delete')).toBeNull()
})

test('호스트가 아닌 사용자는 쿠폰 관리 주소를 직접 열어도 재고를 요청하지 않는다', async () => {
  await router.push('/host/events/7/coupons')
  await vi.waitFor(() => expect(root.textContent).toContain('행사 호스트만'))
  expect(api.get).not.toHaveBeenCalledWith('/api/events/7/giveaways')
  expect(root.querySelector('.stock')).toBeNull()
})

test('비어 있는 쿠폰 관리 화면에서 선착순·추첨으로 이동할 수 있다', async () => {
  hostInventory([])
  await router.push('/host/events/7/coupons')
  await vi.waitFor(() =>
    expect(root.textContent).toContain('쿠폰을 등록할 대상이 없어요'),
  )
  expect(root.querySelector('main a').getAttribute('href')).toBe(
    '/host/events/7/giveaways',
  )
})
