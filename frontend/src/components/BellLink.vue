<script setup>
import { useRoute } from 'vue-router'

// 알림 화면의 뒤로가기가 지금 화면으로 돌아오도록 주소를 넘긴다.
const route = useRoute()
</script>

<template>
  <RouterLink
    :to="{ path: '/notifications', query: { from: route.fullPath } }"
    class="bell"
    aria-label="알림 목록"
  >
    <svg
      width="22"
      height="22"
      viewBox="0 0 24 24"
      fill="none"
      stroke="currentColor"
      stroke-width="2"
      stroke-linecap="round"
      stroke-linejoin="round"
      aria-hidden="true"
    >
      <path d="M18 8a6 6 0 0 0-12 0c0 7-3 9-3 9h18s-3-2-3-9" />
      <path d="M13.7 21a2 2 0 0 1-3.4 0" />
    </svg>
  </RouterLink>
</template>

<style scoped>
.bell {
  width: 44px;
  height: 44px;
  display: flex;
  align-items: center;
  justify-content: center;
}
</style>
