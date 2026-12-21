// 행사방 채팅 상태(SPEC 9.2, CHAT-12).
// - 방 구독 승인(ROOM_JOINED)의 fromSeq보다 큰 채팅만 보인다. 승인 전에 온 묶음은 보관했다가 걸러 낸다.
// - 실시간 묶음과 내 접수 응답(CHAT_ACCEPTED)을 seq로 합쳐 한 번씩, 접수 순서대로 보인다.
// - 아직 응답이 없거나 거절된 내 채팅은 맨 아래에 따로 보인다.

export const MAX_MESSAGES = 300

export function createChatState(myUserId) {
  return {
    myUserId,
    fromSeq: null,
    buffered: [],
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
  state.buffered = []
  addItems(state, waiting)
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

export function accepted(state, { clientMsgId, seq, acceptedAt }) {
  const mine = state.pending.get(clientMsgId)
  if (!mine) {
    return
  }
  state.pending.delete(clientMsgId)
  if (!state.bySeq.has(seq)) {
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
    mine.status = 'failed'
    mine.reason = reason
  }
}

export function forget(state, clientMsgId) {
  state.pending.delete(clientMsgId)
}

export function timeline(state) {
  const confirmed = [...state.bySeq.values()].sort((a, b) => a.seq - b.seq)
  return [...confirmed, ...state.pending.values()]
}

function addItems(state, items) {
  for (const item of items) {
    if (item.seq <= state.fromSeq) {
      continue
    }
    const known = state.bySeq.get(item.seq)
    state.bySeq.set(item.seq, {
      ...item,
      mine: item.userId === state.myUserId,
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
