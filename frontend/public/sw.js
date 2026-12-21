// 기기 알림 서비스 워커(NOTI-04). 서버가 보낸 {title, body, url, tag}로 알림을 띄우고,
// 누르면 열린 큐콕 창을 그 주소로 옮기거나 새 창을 연다.
self.addEventListener('install', () => self.skipWaiting())
self.addEventListener('activate', (event) =>
  event.waitUntil(self.clients.claim()),
)

self.addEventListener('push', (event) => {
  let message
  try {
    message = event.data ? event.data.json() : {}
  } catch {
    message = {}
  }
  const title = message.title || '큐콕'
  event.waitUntil(
    self.registration.showNotification(title, {
      body: message.body || '',
      tag: message.tag,
      icon: '/icon-192.png',
      badge: '/icon-192.png',
      data: { url: sameOriginPath(message.url) },
    }),
  )
})

self.addEventListener('notificationclick', (event) => {
  event.notification.close()
  const url = new URL(event.notification.data?.url || '/', self.location.origin)
    .href
  event.waitUntil(
    self.clients
      .matchAll({ type: 'window', includeUncontrolled: true })
      .then((windows) => {
        const open = windows.find((client) =>
          client.url.startsWith(self.location.origin),
        )
        if (open) {
          return open.navigate(url).then((client) => (client ?? open).focus())
        }
        return self.clients.openWindow(url)
      }),
  )
})

// 알림 주소는 같은 사이트 경로만 연다.
function sameOriginPath(path) {
  return typeof path === 'string' && /^\/(?![/\\])/.test(path) ? path : '/'
}
