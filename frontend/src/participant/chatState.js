// 행사방 채팅 상태(SPEC 9.2, CHAT-12).
// - 구독 승인 시점까지는 개인 이력, 이후에는 실시간 묶음을 표시한다. 승인 전에 온 묶음은 보관했다가 걸러 낸다.
// - 실시간 묶음과 내 접수 응답(CHAT_ACCEPTED)을 seq로 합쳐 한 번씩, 접수 순서대로 보인다.
// - 아직 응답이 없거나 거절된 내 채팅은 맨 아래에 따로 보인다.
// - 연결이 끊겨 응답을 못 받은 채팅은 NO_RESPONSE로 바꿔 같은 clientMsgId로 다시 보낼 수 있게 한다.

export const MAX_MESSAGES = 300
// 서버는 같은 clientMsgId의 처음 접수 결과를 600초 동안 기억한다(SPEC 7.2 dedup).
// 그 뒤 같은 ID로 보내면 새 순번으로 접수되지만 저장은 건너뛰므로, 여유를 두고 그 전까지만 같은 ID로 다시 보낸다.
export const SAME_ID_RETRY_MS = 580_000

export function createChatState(myUserId) {
  return {
    myUserId,
    fromSeq: null,
    historyEnd: null,
    buffered: new Map(),
    earlyAccepts: [],
    bySeq: new Map(),
    pending: new Map(),
  }
}

/** 다시 구독하면 새 경계를 받을 때까지 묶음을 보관한다. */
export function resetBoundary(state) {
  state.fromSeq = null
}

export function roomJoined(state, fromSeq, recent = []) {
  state.fromSeq = fromSeq
  // 구독 경계 이전은 서버가 이 연결에 보낸 최근 이력만 신뢰한다.
  // 내 전송 응답을 놓친 경우 같은 문장이 아닌 정확한 전송 ID로 대기 행을 정리한다.
  for (const { ownClientMsgId, ...item } of recent) {
    if (item.seq > fromSeq) continue
    const mine = item.userId === state.myUserId
    if (mine && ownClientMsgId) state.pending.delete(ownClientMsgId)
    state.bySeq.set(item.seq, { ...item, mine })
    state.historyEnd = item.seq
  }
  const waiting = state.buffered
  const early = state.earlyAccepts
  state.buffered = new Map()
  state.earlyAccepts = []
  addItems(state, waiting.values())
  for (const reply of early) {
    accepted(state, reply)
  }
}

export function chatBatch(state, items) {
  if (state.fromSeq === null) {
    // 늦은 과거 묶음이 먼저 도착한 새 채팅을 밀어내지 않도록 순번으로 제한한다.
    for (const item of items) state.buffered.set(item.seq, item)
    trim(state.buffered)
    return
  }
  addItems(state, items)
}

/** sentAt은 처음 보낸 시각이다. 같은 ID로 다시 보낼 때는 처음 값을 넘긴다. */
export function sending(state, clientMsgId, text, sentAt = Date.now()) {
  state.pending.set(clientMsgId, {
    clientMsgId,
    text,
    sentAt,
    status: 'sending',
  })
}

// 접수됐는지 알 수 없는 결과. 응답을 못 받았거나, 서버가 Redis 응답 시간 초과로 일시 오류를 돌려준 경우다.
const UNCERTAIN = new Set(['NO_RESPONSE', 'TEMPORARILY_UNAVAILABLE'])

/**
 * 다시 보낼 때 쓸 clientMsgId. 결과를 모르는 채팅은 서버의 중복 방지 기간 안에서만 같은 ID로 보내
 * 한 번만 접수되게 한다. 접수되지 않은 것이 확실한 거절이나 기간이 지난 채팅은 null(새 ID).
 */
export function retryId(mine, now = Date.now()) {
  return UNCERTAIN.has(mine.reason) && now - mine.sentAt < SAME_ID_RETRY_MS
    ? mine.clientMsgId
    : null
}

const JOIN_RETRY_BASE_MS = 1000
const JOIN_RETRY_MAX_MS = 30_000

/**
 * 방 구독 실패(ROOM_JOIN_FAILED) 뒤 다시 구독할 때까지 기다릴 시간. 1초부터 두 배씩 30초까지 늘리고,
 * 참여자가 한꺼번에 다시 오지 않게 절반에서 전부 사이로 흔든다. attempt는 0부터 센다.
 */
export function joinRetryDelay(attempt, random = Math.random) {
  const ceiling = Math.min(JOIN_RETRY_MAX_MS, JOIN_RETRY_BASE_MS * 2 ** attempt)
  return Math.round(ceiling * (0.5 + random() * 0.5))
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
    trim(state.bySeq)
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

/**
 * 자동 스크롤 판단용 키. 맨 끝 항목만 보면 거절된 내 채팅이 맨 아래에 남은 동안 새 채팅을 놓친다.
 * 마지막 확정 순번과 내 대기 채팅 목록을 따로 담는다.
 */
export function scrollKey(items) {
  let lastSeq = ''
  const mine = []
  for (const item of items) {
    if (item.seq === undefined) {
      mine.push(`${item.clientMsgId}:${item.status}`)
    } else {
      lastSeq = item.seq
    }
  }
  return `${lastSeq}|${mine.join(',')}`
}

/** 키 변화가 내 전송(대기 채팅 변화)인지 새 채팅인지. 같으면 null. */
export function scrollChange(before, after) {
  if (before === after) {
    return null
  }
  const mineBefore = before.slice(before.indexOf('|'))
  const mineAfter = after.slice(after.indexOf('|'))
  return mineBefore === mineAfter ? 'incoming' : 'mine'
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
  trim(state.bySeq)
}

function trim(messages) {
  if (messages.size <= MAX_MESSAGES) {
    return
  }
  const oldest = [...messages.keys()].sort((a, b) => a - b)
  for (const seq of oldest.slice(0, messages.size - MAX_MESSAGES)) {
    messages.delete(seq)
  }
}
