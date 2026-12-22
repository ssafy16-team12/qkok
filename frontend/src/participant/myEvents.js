// 참여한 행사 목록(GET /api/me/events)의 한 줄. 상태 이름과 눌렀을 때 갈 화면을 정한다.
// 직접 연 행사는 호스트 대시보드로, 참여한 행사는 행사방으로 연다(종료된 행사는 행사방이 결과 링크를 보인다).

const STATUS_LABELS = {
  SCHEDULED: '준비 중',
  LIVE: '진행 중',
  ENDED: '종료',
}

export function eventEntry(event) {
  const host = event.myRole === 'HOST'
  const params = { eventId: event.id }
  return {
    ...event,
    statusLabel: STATUS_LABELS[event.status] ?? event.status,
    live: event.status === 'LIVE',
    host,
    open: { name: host ? 'host-event' : 'room', params },
    board: { name: 'board', params },
  }
}

export function currentEvent(events) {
  return (
    events?.find((event) => event.live) ??
    events?.find((event) => event.status === 'SCHEDULED')
  )
}
