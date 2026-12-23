import { expect, test } from 'vitest'

import {
  MAX_MESSAGES,
  accepted,
  chatBatch,
  createChatState,
  markUnconfirmed,
  joinRetryDelay,
  retryId,
  scrollChange,
  scrollKey,
  rejected,
  roomJoined,
  resetBoundary,
  sending,
  timeline,
} from './chatState.js'

const item = (seq, userId = 2, text = `m${seq}`) => ({
  seq,
  userId,
  nickname: `u${userId}`,
  text,
  acceptedAt: '2026-12-21T00:00:00Z',
})

test('구독 승인 전에 온 묶음은 보관했다가 경계 이후 채팅만 보인다', () => {
  const state = createChatState(1)

  chatBatch(state, [item(4), item(5), item(6)])
  roomJoined(state, 5)

  expect(timeline(state).map((m) => m.seq)).toEqual([6])
})

test('묶음 순서가 섞여도 seq 순서로 한 번씩 보인다', () => {
  const state = createChatState(1)
  roomJoined(state, 0)

  chatBatch(state, [item(3), item(1)])
  chatBatch(state, [item(2), item(3)])

  expect(timeline(state).map((m) => m.seq)).toEqual([1, 2, 3])
})

test('내 접수 응답과 실시간 묶음이 겹쳐도 한 번만 보이고 내 채팅으로 표시한다', () => {
  const state = createChatState(1)
  roomJoined(state, 0)

  sending(state, 'c1', '저요')
  expect(timeline(state).at(-1)).toMatchObject({ status: 'sending' })

  accepted(state, { clientMsgId: 'c1', seq: 7, acceptedAt: 'x' })
  chatBatch(state, [item(7, 1, '저요')])

  const shown = timeline(state)
  expect(shown).toHaveLength(1)
  expect(shown[0]).toMatchObject({ seq: 7, mine: true, nickname: 'u1' })
})

test('거절된 내 채팅은 사유와 함께 남는다', () => {
  const state = createChatState(1)
  roomJoined(state, 0)

  sending(state, 'c2', '한 번 더')
  rejected(state, { clientMsgId: 'c2', reason: 'RATE_LIMITED' })

  expect(timeline(state)).toMatchObject([
    {
      clientMsgId: 'c2',
      text: '한 번 더',
      status: 'failed',
      reason: 'RATE_LIMITED',
    },
  ])
})

test('오래된 채팅은 최대 개수만 남긴다', () => {
  const state = createChatState(1)
  roomJoined(state, 0)

  chatBatch(
    state,
    Array.from({ length: MAX_MESSAGES + 5 }, (_, i) => item(i + 1)),
  )

  const shown = timeline(state)
  expect(shown).toHaveLength(MAX_MESSAGES)
  expect(shown[0].seq).toBe(6)
})

test('실시간 묶음이 내 접수 응답보다 먼저 와도 한 번만 보인다', () => {
  const state = createChatState(1)
  roomJoined(state, 0)

  sending(state, 'c3', '응모')
  chatBatch(state, [item(9, 1, '응모')])
  expect(timeline(state)).toHaveLength(1)

  accepted(state, { clientMsgId: 'c3', seq: 9, acceptedAt: 'x' })

  expect(timeline(state)).toHaveLength(1)
  expect(timeline(state)[0]).toMatchObject({ seq: 9, mine: true })
})

test('구독 승인 전에 온 접수 응답은 보관했다가 경계 이후 것만 보인다', () => {
  const state = createChatState(1)
  sending(state, 'old', '경계 전')
  sending(state, 'new', '경계 뒤')

  accepted(state, { clientMsgId: 'old', seq: 4, acceptedAt: 'x' })
  accepted(state, { clientMsgId: 'new', seq: 6, acceptedAt: 'x' })
  roomJoined(state, 5)

  expect(timeline(state).map((m) => m.seq)).toEqual([6])
})

test('연결이 끊기면 응답을 기다리던 채팅을 결과 미확인으로 바꾼다', () => {
  const state = createChatState(1)
  roomJoined(state, 0)
  sending(state, 'c4', '보냈나?')

  markUnconfirmed(state)

  expect(timeline(state)[0]).toMatchObject({
    status: 'failed',
    reason: 'NO_RESPONSE',
  })
})

test('같은 계정 다른 탭의 같은 글이 먼저 와도 내 채팅이 거절되면 사유가 남는다', () => {
  const state = createChatState(1)
  roomJoined(state, 0)
  sending(state, 'mine', '저요')

  // 다른 탭에서 같은 글이 먼저 접수되어 묶음으로 온다.
  chatBatch(state, [item(7, 1, '저요')])
  expect(timeline(state)).toHaveLength(1)

  rejected(state, { clientMsgId: 'mine', reason: 'RATE_LIMITED' })

  expect(timeline(state).map((m) => m.seq ?? m.clientMsgId)).toEqual([
    7,
    'mine',
  ])
  expect(timeline(state)[1]).toMatchObject({
    status: 'failed',
    reason: 'RATE_LIMITED',
  })
})

test('같은 글을 두 번 보내면 묶음 하나는 보내는 중 하나만 대신한다', () => {
  const state = createChatState(1)
  roomJoined(state, 0)
  sending(state, 'a', '네')
  sending(state, 'b', '네')

  chatBatch(state, [item(3, 1, '네')])

  expect(timeline(state)).toHaveLength(2)
  accepted(state, { clientMsgId: 'a', seq: 3, acceptedAt: 'x' })
  accepted(state, { clientMsgId: 'b', seq: 4, acceptedAt: 'x' })
  expect(timeline(state).map((m) => m.seq)).toEqual([3, 4])
})

test('거절된 내 채팅이 맨 아래에 남아 있어도 새 채팅이 오면 들어온 변화로 본다', () => {
  const state = createChatState(1)
  roomJoined(state, 0)
  sending(state, 'mine', '빨리')
  rejected(state, { clientMsgId: 'mine', reason: 'RATE_LIMITED' })
  const before = scrollKey(timeline(state))

  chatBatch(state, [item(5)])

  expect(scrollChange(before, scrollKey(timeline(state)))).toBe('incoming')
})

test('내가 보내거나 내 채팅 상태가 바뀌면 내 변화로 본다', () => {
  const state = createChatState(1)
  roomJoined(state, 0)
  const before = scrollKey(timeline(state))

  sending(state, 'mine', '안녕')

  expect(scrollChange(before, scrollKey(timeline(state)))).toBe('mine')
})

test('결과 미확인 채팅은 처음 보낸 지 서버 중복 방지 기간 안에서만 같은 ID로 다시 보낸다', () => {
  const state = createChatState(1)
  roomJoined(state, 0)
  sending(state, 'lost', '응모', 1000)
  markUnconfirmed(state)
  const [lost] = timeline(state)

  expect(retryId(lost, 1000 + 60_000)).toBe('lost')
  // 기간이 지나면 서버가 새 채팅으로 접수하지만 저장은 건너뛰니 새 ID로 보낸다.
  expect(retryId(lost, 1000 + 600_000)).toBeNull()
  // 거절된 채팅은 접수되지 않았으니 언제나 새 ID다.
  expect(retryId({ ...lost, reason: 'RATE_LIMITED' }, 1000)).toBeNull()
})

test('서버 일시 오류로 거절된 채팅도 접수됐을 수 있어 같은 ID로 다시 보낸다', () => {
  const state = createChatState(1)
  roomJoined(state, 0)
  sending(state, 'maybe', '응모', 1000)
  rejected(state, { clientMsgId: 'maybe', reason: 'TEMPORARILY_UNAVAILABLE' })
  const [maybe] = timeline(state)

  expect(retryId(maybe, 2000)).toBe('maybe')
  expect(retryId(maybe, 1000 + 600_000)).toBeNull()
})

test('방 구독 재시도는 점점 늘어나는 간격에 흔들림을 섞고 상한을 둔다', () => {
  expect(joinRetryDelay(0, () => 1)).toBe(1000)
  expect(joinRetryDelay(0, () => 0)).toBe(500)
  expect(joinRetryDelay(3, () => 1)).toBe(8000)
  expect(joinRetryDelay(20, () => 1)).toBe(30000)
})

test('첫 입장 시 승인 경계까지 50건을 복원하고 대기 중인 실시간 묶음의 중복을 거른다', () => {
  const state = createChatState(1)
  chatBatch(state, [item(9), item(60), item(61)])
  roomJoined(
    state,
    60,
    Array.from({ length: 50 }, (_, i) => item(i + 11)),
  )
  chatBatch(state, [item(60), item(61), item(62)])
  expect(timeline(state).map((m) => m.seq)).toEqual(
    Array.from({ length: 52 }, (_, i) => i + 11),
  )
  expect(state.historyEnd).toBe(60)
})

test('재구독 때 기존 행과 내 접수 응답 사이에 빠진 순번도 채운다', () => {
  const state = createChatState(1)
  roomJoined(state, 1, [item(1)])
  sending(state, 'mine', '자료')
  accepted(state, { clientMsgId: 'mine', seq: 4, acceptedAt: 'x' })
  resetBoundary(state)
  chatBatch(state, [item(6), item(5)])
  roomJoined(state, 5, [item(2), item(3), item(4, 1, '자료'), item(5)])
  expect(timeline(state).map((m) => m.seq)).toEqual([1, 2, 3, 4, 5, 6])
  expect(timeline(state)[3]).toMatchObject({ mine: true, nickname: 'u1' })
})

test('응답이 유실된 내 채팅은 본인 이력의 전송 ID로만 정리한다', () => {
  const state = createChatState(1)
  roomJoined(state, 0)
  sending(state, 'a', '안녕')
  sending(state, 'b', '안녕')
  markUnconfirmed(state)
  resetBoundary(state)
  roomJoined(state, 2, [
    { ...item(1, 1, '안녕'), ownClientMsgId: 'a' },
    item(2, 2, '안녕'),
  ])
  expect(timeline(state)).toMatchObject([
    { seq: 1, mine: true },
    { seq: 2, mine: false },
    { clientMsgId: 'b', status: 'failed' },
  ])
})

test('승인 대기 중 뒤늦은 과거 묶음이 최신 채팅을 밀어내지 않는다', () => {
  const state = createChatState(1)
  chatBatch(state, [item(501), item(502)])
  chatBatch(
    state,
    Array.from({ length: 500 }, (_, i) => item(i + 1)),
  )
  roomJoined(state, 500, [item(500)])
  expect(timeline(state).map((m) => m.seq)).toEqual([500, 501, 502])
})
