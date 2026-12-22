import { createPinia } from 'pinia'
import { createApp } from 'vue'

import AppRoot from './AppRoot.vue'
import { onUnauthenticated } from './api/http.js'
import { createAppRouter } from './router.js'
import { useSessionStore } from './stores/session.js'
import { useThemeStore } from './stores/theme.js'
import './styles/theme.css'
import './styles/host.css'

// 전역 상태(로그인, 테마, 도메인 데이터)는 Pinia store에 둔다. 라우터 가드가 store를 쓰므로 먼저 등록한다.
const pinia = createPinia()
const app = createApp(AppRoot).use(pinia)
useThemeStore(pinia).init()
const router = createAppRouter()
const session = useSessionStore(pinia)

// 로그인이 풀린 채 로그인이 필요한 화면에 있으면 로그인 화면으로 보낸다.
onUnauthenticated(() => {
  session.signedOut()
  const current = router.currentRoute.value
  if (current.meta.requiresAuth) {
    router.replace({ name: 'login', query: { next: current.fullPath } })
  }
})

app.use(router).mount('#app')
