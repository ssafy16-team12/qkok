// 기기 알림 켜기(NOTI-01). 서비스 워커를 등록하고 브라우저 Push 구독을 서버에 저장한다.
// 서버 계약: GET /api/push/vapid-public-key → {publicKey}, POST /api/push/subscriptions {endpoint, keys}
import { api } from '../api/http.js'

export const PUSH_STATE = {
  UNSUPPORTED: 'unsupported', // 브라우저가 Push를 지원하지 않음
  IOS_NEEDS_HOME: 'ios-needs-home', // 아이폰에서 홈 화면에 추가하지 않고 열었음
  DENIED: 'denied', // 사용자가 알림을 거부함
  OFF: 'off', // 켤 수 있음
  ON: 'on', // 이 기기에서 구독 중
}

export async function pushState(env = globalThis) {
  const nav = env.navigator
  if (!nav?.serviceWorker || !env.PushManager || !env.Notification) {
    return isIos(nav) && !isStandalone(env)
      ? PUSH_STATE.IOS_NEEDS_HOME
      : PUSH_STATE.UNSUPPORTED
  }
  if (env.Notification.permission === 'denied') {
    return PUSH_STATE.DENIED
  }
  const registration = await nav.serviceWorker.getRegistration()
  const subscription = await registration?.pushManager.getSubscription()
  return subscription && env.Notification.permission === 'granted'
    ? PUSH_STATE.ON
    : PUSH_STATE.OFF
}

/** 사용자가 버튼을 눌렀을 때만 부른다(브라우저가 권한 요청을 사용자 동작에서만 허용). */
export async function enablePush(env = globalThis) {
  const permission = await env.Notification.requestPermission()
  if (permission !== 'granted') {
    return PUSH_STATE.DENIED
  }
  const registration = await env.navigator.serviceWorker.register('/sw.js')
  await env.navigator.serviceWorker.ready
  const { publicKey } = await api.get('/api/push/vapid-public-key')
  if (!publicKey) {
    throw new Error('서버에 알림 설정이 없어요.')
  }
  const subscription =
    (await registration.pushManager.getSubscription()) ??
    (await registration.pushManager.subscribe({
      userVisibleOnly: true,
      applicationServerKey: base64UrlToBytes(publicKey),
    }))
  const { endpoint, keys } = subscription.toJSON()
  await api.post('/api/push/subscriptions', { endpoint, keys })
  return PUSH_STATE.ON
}

export function base64UrlToBytes(value) {
  const padded =
    value.replace(/-/g, '+').replace(/_/g, '/') +
    '='.repeat((4 - (value.length % 4)) % 4)
  return Uint8Array.from(atob(padded), (char) => char.charCodeAt(0))
}

function isIos(nav) {
  return /iPhone|iPad|iPod/.test(nav?.userAgent ?? '')
}

function isStandalone(env) {
  return (
    env.navigator?.standalone === true ||
    env.matchMedia?.('(display-mode: standalone)').matches === true
  )
}
