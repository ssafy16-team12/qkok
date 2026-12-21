// 행사방 채팅 상태(SPEC 9.2, CHAT-12).
// - 방 구독 승인(ROOM_JOINED)의 fromSeq보다 큰 채팅만 보인다. 승인 전에 온 묶음은 보관했다가 걸러 낸다.
// - 실시간 묶음과 내 접수 응답(CHAT_ACCEPTED)을 seq로 합쳐 한 번씩, 접수 순서대로 보인다.
// - 아직 응답이 없거나 거절된 내 채팅은 맨 아래에 따로 보인다.
// - 연결이 끊겨 응답을 못 받은 채팅은 NO_RESPONSE로 바꿔 같은 clientMsgId로 다시 보낼 수 있게 한다.

export const MAX_MESSAGES = 300

export function createChatState(myUserId) {
  return {
    myUserId,
    fromSeq: null,
    buffered: [],
    earlyAccepts: [],
    bySeq: new Map(),
    pending: new Map(),
  }
}

/** 다시 구독하면 새 경계를 받을 때까지 묶음을 보관한다. */
export function resetBoundary(state) {
  state.fromSeq = null
}

export function roomJoined(state, fromSeq) {
  state.fromSeq = fromSeq
  const waiting = state.buffered
  const early = state.earlyAccepts
  state.buffered = []
  state.earlyAccepts = []
  addItems(state, waiting)
  for (const reply of early) {
    accepted(state, reply)
  }
}

export function chatBatch(state, items) {
  if (state.fromSeq === null) {
    state.buffered.push(...items)
    return
  }
  addItems(state, items)
}

export function sending(state, clientMsgId, text) {
  state.pending.set(clientMsgId, { clientMsgId, text, status: 'sending' })
}

export function accepted(state, reply) {
  if (state.fromSeq === null) {
    state.earlyAccepts.push(reply)
    return
  }
  const { clientMsgId, seq, acceptedAt } = reply
  const mine = state.pending.get(clientMsgId)
  if (!mine) {
    return
  }
  state.pending.delete(clientMsgId)
  // 구독 승인 경계 이전에 접수된 채팅은 이 구독에서 보이지 않는다(SPEC 9.2).
  if (seq > state.fromSeq && !state.bySeq.has(seq)) {
    state.bySeq.set(seq, {
      seq,
      userId: state.myUserId,
      nickname: null,
      text: mine.text,
      acceptedAt,
      mine: true,
    })
    trim(state)
  }
}

export function rejected(state, { clientMsgId, reason }) {
  const mine = state.pending.get(clientMsgId)
  if (mine) {
    // 같은 글의 묶음은 다른 탭에서 보낸 것이었다. 이 채팅의 거절을 다시 보인다.
    delete mine.seenSeq
    mine.status = 'failed'
    mine.reason = reason
  }
}

export function forget(state, clientMsgId) {
  state.pending.delete(clientMsgId)
}

/** 연결이 끊기면 응답을 기다리던 채팅은 결과를 알 수 없다. 다시 보내기를 열어 둔다. */
export function markUnconfirmed(state) {
  for (const mine of state.pending.values()) {
    if (mine.seenSeq !== undefined) {
      // 같은 글이 묶음으로 왔으니 접수된 것으로 본다.
      state.pending.delete(mine.clientMsgId)
    } else if (mine.status === 'sending') {
      mine.status = 'failed'
      mine.reason = 'NO_RESPONSE'
    }
  }
}

export function timeline(state) {
  const confirmed = [...state.bySeq.values()].sort((a, b) => a.seq - b.seq)
  const waiting = [...state.pending.values()].filter(
    (mine) => mine.seenSeq === undefined,
  )
  return [...confirmed, ...waiting]
}

function addItems(state, items) {
  for (const item of items) {
    if (item.seq <= state.fromSeq) {
      continue
    }
    const known = state.bySeq.get(item.seq)
    const mine = item.userId === state.myUserId
    if (mine && !known) {
      // 접수 응답보다 묶음이 먼저 오면 같은 글의 보내는 중 항목을 가린다.
      // 묶음에는 clientMsgId가 없어 같은 계정의 다른 탭 글일 수 있으니, 자기 응답이 올 때까지 지우지 않는다.
      const waiting = [...state.pending.values()].find(
        (p) =>
          p.status === 'sending' &&
          p.seenSeq === undefined &&
          p.text === item.text,
      )
      if (waiting) {
        waiting.seenSeq = item.seq
      }
    }
    state.bySeq.set(item.seq, {
      ...item,
      mine,
      // 내 접수 응답으로 먼저 넣은 채팅에는 닉네임이 없으니 묶음 값으로 채운다.
      nickname: item.nickname ?? known?.nickname ?? null,
    })
  }
  trim(state)
}

function trim(state) {
  if (state.bySeq.size <= MAX_MESSAGES) {
    return
  }
  const oldest = [...state.bySeq.keys()].sort((a, b) => a - b)
  for (const seq of oldest.slice(0, state.bySeq.size - MAX_MESSAGES)) {
    state.bySeq.delete(seq)
  }
}
