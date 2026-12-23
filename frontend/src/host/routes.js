// 호스트 화면 경로(`/host` 아래). 모두 로그인이 필요하고, 호스트 권한은 각 화면이 서버 응답으로 확인한다.
// 참여자 화면과 경로 파일을 나눠 두 담당자가 따로 고칠 수 있게 한다.
const host = { requiresAuth: true }

export const hostRoutes = [
  {
    path: '/host/new',
    name: 'host-create',
    component: () => import('../pages/host/HostCreatePage.vue'),
    meta: host,
  },
  {
    path: '/host/events/:eventId(\\d+)',
    name: 'host-event',
    component: () => import('../pages/host/HostDashboardPage.vue'),
    props: true,
    meta: host,
  },
  {
    path: '/host/events/:eventId(\\d+)/questions',
    name: 'host-questions',
    component: () => import('../pages/host/HostQuestionsPage.vue'),
    props: true,
    meta: host,
  },
  {
    path: '/host/events/:eventId(\\d+)/giveaways',
    name: 'host-giveaways',
    component: () => import('../pages/host/HostGiveawaysPage.vue'),
    props: true,
    meta: host,
  },
  {
    path: '/host/events/:eventId(\\d+)/giveaways/new',
    name: 'host-giveaway-new',
    component: () => import('../pages/host/HostGiveawayNewPage.vue'),
    props: true,
    meta: host,
  },
  {
    path: '/host/events/:eventId(\\d+)/coupons',
    name: 'host-coupon-list',
    component: () => import('../pages/host/HostCouponListPage.vue'),
    props: true,
    meta: host,
  },
  {
    path: '/host/events/:eventId(\\d+)/giveaways/:giveawayId(\\d+)/coupons',
    name: 'host-coupons',
    component: () => import('../pages/host/HostCouponsPage.vue'),
    props: true,
    meta: host,
  },
]
