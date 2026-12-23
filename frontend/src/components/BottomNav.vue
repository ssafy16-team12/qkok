<script setup>
import { useRoute } from 'vue-router'

const props = defineProps({ group: { type: String, default: 'account' } })
const route = useRoute()
const icons = {
  home: 'M4 11l8-7 8 7v9h-5v-6H9v6H4z',
  gift: 'M4 11h16v9H4zM3 7h18v4H3zM12 7v13M12 7C9 7 7 6 7 4.5S10 2.5 12 7c2-4.5 5-4 5-2.5S15 7 12 7',
  history: 'M12 7v5l3 2M21 12a9 9 0 1 1-18 0 9 9 0 0 1 18 0z',
  me: 'M16 8a4 4 0 1 1-8 0 4 4 0 0 1 8 0zM4 21c0-4 3.5-6 8-6s8 2 8 6',
  chat: 'M21 12a8 8 0 0 1-11.5 7.2L4 21l1.5-5A8 8 0 1 1 21 12z',
  question:
    'M9 9a3 3 0 1 1 4 2.8c-.8.4-1 1-1 2M12 17.5v.1M21 12a9 9 0 1 1-18 0 9 9 0 0 1 18 0z',
  coupon: 'M3 5h18v5a2 2 0 0 0 0 4v5H3v-5a2 2 0 0 0 0-4zM15 5v2m0 4v2m0 4v2',
  manage:
    'M4 7h10M18 7h2M4 17h2M10 17h10M18 7a2 2 0 1 1-4 0 2 2 0 0 1 4 0zM10 17a2 2 0 1 1-4 0 2 2 0 0 1 4 0z',
}
const groups = {
  account: [
    ['home', '홈', 'home'],
    ['my-wins', '당첨함', 'gift'],
    ['my-events', '참여한 행사', 'history'],
    ['me', '내 정보', 'me'],
  ],
  room: [
    ['room', '채팅', 'chat'],
    ['my-questions', '내 질문', 'question'],
    ['board', '경품', 'gift'],
  ],
  host: [
    ['host-questions', '질문', 'question'],
    ['host-giveaways', '선착순·추첨', 'gift'],
    ['host-coupon-list', '쿠폰', 'coupon'],
    ['host-event', '행사 관리', 'manage'],
  ],
}
// 다른 탭이나 알림에서 보관 중인 방도 원래 행사 링크를 유지한다.
const params =
  props.group === 'account' ? {} : { eventId: route.params.eventId }
</script>
<template>
  <nav class="bottom-nav" aria-label="메뉴">
    <RouterLink
      v-for="[name, label, icon] in groups[group]"
      :key="name"
      :to="{ name, params }"
    >
      <svg
        width="22"
        height="22"
        viewBox="0 0 24 24"
        fill="none"
        stroke="currentColor"
        :stroke-width="name === route.name ? 2.4 : 1.8"
        stroke-linecap="round"
        stroke-linejoin="round"
        aria-hidden="true"
      >
        <path :d="icons[icon]" /></svg
      >{{ label }}</RouterLink
    >
  </nav>
</template>
<style scoped>
.bottom-nav {
  margin-top: auto;
  position: sticky;
  bottom: 0;
  z-index: 3;
  background: var(--qk-surface);
  flex: none;
  display: flex;
  padding: 0 8px max(env(safe-area-inset-bottom), 8px);
  border-top: 1px solid var(--qk-divider);
  color: var(--qk-text-muted);
}
a {
  flex: 1;
  display: flex;
  align-items: center;
  justify-content: center;
  flex-direction: column;
  gap: 3px;
  min-height: 52px;
  font-weight: 500;
  font-size: 12px;
}
.router-link-exact-active {
  font-weight: 700;
  color: var(--qk-text);
}
@media (max-height: 720px) {
  .bottom-nav {
    padding-bottom: env(safe-area-inset-bottom);
  }
}
</style>
