import { createApp } from 'vue'

import AppRoot from './AppRoot.vue'
import { onUnauthenticated } from './api/http.js'
import { session } from './auth/session.js'
import { createAppRouter } from './router.js'
import { initTheme } from './theme/theme.js'
import './styles/theme.css'
import './styles/host.css'

initTheme()
const router = createAppRouter()

// 로그인이 풀린 채 로그인이 필요한 화면에 있으면 로그인 화면으로 보낸다.
onUnauthenticated(() => {
  session.user = null
  const current = router.currentRoute.value
  if (current.meta.requiresAuth) {
    router.replace({ name: 'login', query: { next: current.fullPath } })
  }
})

createApp(AppRoot).use(router).mount('#app')
