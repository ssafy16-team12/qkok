import { createRouter, createWebHistory } from 'vue-router'

import { takeNextPath } from './auth/session.js'
import { hostRoutes } from './host/routes.js'
import BoardPage from './pages/BoardPage.vue'
import HomePage from './pages/HomePage.vue'
import JoinCodePage from './pages/JoinCodePage.vue'
import JoinEventPage from './pages/JoinEventPage.vue'
import LoginPage from './pages/LoginPage.vue'
import MyEventsPage from './pages/MyEventsPage.vue'
import MyPage from './pages/MyPage.vue'
import MyQuestionsPage from './pages/MyQuestionsPage.vue'
import MyWinsPage from './pages/MyWinsPage.vue'
import NotificationsPage from './pages/NotificationsPage.vue'
import RoomPage from './pages/RoomPage.vue'
import { useSessionStore } from './stores/session.js'

// 참여자 화면은 최상위 경로, 호스트 화면은 `/host` 아래에 둔다.
// 로그인이 필요한 화면은 meta.requiresAuth를 단다.
const auth = { requiresAuth: true }

export const routes = [
  { path: '/', name: 'home', component: HomePage, meta: auth },
  { path: '/login', name: 'login', component: LoginPage },
  { path: '/join', name: 'join', component: JoinCodePage },
  { path: '/join/:code', name: 'join-event', component: JoinEventPage },
  {
    path: '/events/:eventId(\\d+)',
    name: 'room',
    component: RoomPage,
    meta: auth,
  },
  {
    path: '/events/:eventId(\\d+)/board',
    name: 'board',
    component: BoardPage,
    meta: auth,
  },
  {
    path: '/events/:eventId(\\d+)/questions',
    name: 'my-questions',
    component: MyQuestionsPage,
    meta: auth,
  },
  { path: '/me', name: 'me', component: MyPage, meta: auth },
  { path: '/me/wins', name: 'my-wins', component: MyWinsPage, meta: auth },
  {
    path: '/me/events',
    name: 'my-events',
    component: MyEventsPage,
    meta: auth,
  },
  {
    path: '/notifications',
    name: 'notifications',
    component: NotificationsPage,
    meta: auth,
  },
  ...hostRoutes,
  { path: '/:pathMatch(.*)*', redirect: '/' },
]

export function createAppRouter(history = createWebHistory()) {
  const router = createRouter({ history, routes })

  router.beforeEach(async (to) => {
    const session = useSessionStore()
    // Google 로그인 실패 시 서버가 `/?login=failed`로 보낸다.
    if (to.query.login === 'failed') {
      return { name: 'login', query: { failed: '1' } }
    }
    if (!session.checked) {
      try {
        await session.load()
      } catch {
        // 서버 장애로 로그인 여부를 모르면 로그인 화면에서 안내하고, 다음 이동 때 다시 확인한다.
        return to.name === 'login'
          ? true
          : { name: 'login', query: { next: to.fullPath, unavailable: '1' } }
      }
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
