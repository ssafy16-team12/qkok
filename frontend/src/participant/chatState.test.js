import { expect, test } from 'vitest'

import {
  MAX_MESSAGES,
  accepted,
  chatBatch,
  createChatState,
  markUnconfirmed,
  rejected,
  roomJoined,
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

  expect(timeline(state)).toEqual([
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
