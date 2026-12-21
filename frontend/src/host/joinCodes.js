// 참여 코드는 행사 개설 응답(POST /api/events)에만 있다. 대시보드를 새로고침해도 보이도록 브라우저에 보관한다.
const KEY = 'qkok.host.joinCodes'
const MAX_ENTRIES = 20

export function rememberJoinCode(eventId, joinCode, store = storage()) {
  if (!store) {
    return
  }
  const codes = read(store).filter(([id]) => id !== String(eventId))
  codes.unshift([String(eventId), joinCode])
  try {
    store.setItem(KEY, JSON.stringify(codes.slice(0, MAX_ENTRIES)))
  } catch {
    // 저장 공간이 없거나 막혀 있으면 보관하지 않는다.
  }
}

export function recallJoinCode(eventId, store = storage()) {
  if (!store) {
    return null
  }
  return read(store).find(([id]) => id === String(eventId))?.[1] ?? null
}

function read(store) {
  try {
    const value = JSON.parse(store.getItem(KEY) ?? '[]')
    return Array.isArray(value)
      ? value.filter(
          (entry) =>
            Array.isArray(entry) &&
            typeof entry[0] === 'string' &&
            typeof entry[1] === 'string',
        )
      : []
  } catch {
    return []
  }
}

function storage() {
  try {
    return globalThis.localStorage ?? null
  } catch {
    return null
  }
}
