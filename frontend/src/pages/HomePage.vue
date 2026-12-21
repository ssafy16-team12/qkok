<script setup>
import { ref } from 'vue'
import { useRouter } from 'vue-router'

import { logout, session } from '../auth/session.js'
import QkokLogo from '../components/QkokLogo.vue'

// 참여자 홈(C2)이 들어갈 자리. 공통 뼈대에서는 로그인 확인과 로그아웃만 둔다.
const router = useRouter()
const error = ref('')

async function onLogout() {
  error.value = ''
  try {
    await logout()
    router.replace({ name: 'login' })
  } catch (failure) {
    error.value = failure.message
  }
}
</script>

<template>
  <main class="home">
    <QkokLogo :size="40" />
    <h1>{{ session.user?.nickname }}님, 안녕하세요</h1>
    <p v-if="error" class="qk-error" role="alert">{{ error }}</p>
    <button class="qk-btn qk-btn--secondary" @click="onLogout">로그아웃</button>
  </main>
</template>

<style scoped>
.home {
  display: flex;
  flex-direction: column;
  align-items: flex-start;
  gap: 16px;
  padding: 24px 20px;
}

.home h1 {
  margin: 0;
  font-size: 22px;
}
</style>
