import { createRouter, createWebHistory } from 'vue-router'

import { loadSession, session, takeNextPath } from './auth/session.js'
import HomePage from './pages/HomePage.vue'
import LoginPage from './pages/LoginPage.vue'

// 참여자 화면은 최상위 경로, 호스트 화면은 `/host` 아래에 둔다.
// 로그인이 필요한 화면은 meta.requiresAuth를 단다.
export const routes = [
  {
    path: '/',
    name: 'home',
    component: HomePage,
    meta: { requiresAuth: true },
  },
  { path: '/login', name: 'login', component: LoginPage },
  { path: '/:pathMatch(.*)*', redirect: '/' },
]

export function createAppRouter(history = createWebHistory()) {
  const router = createRouter({ history, routes })

  router.beforeEach(async (to) => {
    // Google 로그인 실패 시 서버가 `/?login=failed`로 보낸다.
    if (to.query.login === 'failed') {
      return { name: 'login', query: { failed: '1' } }
    }
    if (!session.checked) {
      await loadSession().catch(() => null)
    }
    if (session.user) {
      const next = takeNextPath()
      if (next && next !== to.fullPath) {
        return next
      }
      return to.name === 'login' ? { name: 'home' } : true
    }
    if (to.meta.requiresAuth) {
      return { name: 'login', query: { next: to.fullPath } }
    }
    return true
  })

  return router
}
