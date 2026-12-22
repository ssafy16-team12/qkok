// 머리글 뒤로가기의 목적지. 고정 주소 대신 들어온 화면이나 역할에 맞춰 돌려보낸다.
import { safePath } from '../auth/session.js'

export const roomVisitKey = Symbol('roomVisit')

/** 알림 화면은 종 아이콘을 누른 화면(`from`)으로 돌아간다. 같은 사이트 경로만 받는다. */
export function notificationsBack(from) {
  if (typeof from !== 'string' || from === '') {
    return '/'
  }
  const path = safePath(from)
  return path.startsWith('/notifications') ? '/' : path
}

/** 행사방은 호스트면 호스트 대시보드로, 참여자는 홈으로 돌아간다. */
export function roomBack(event, eventId) {
  return event?.myRole === 'HOST'
    ? { name: 'host-event', params: { eventId } }
    : '/'
}
