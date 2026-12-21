<script setup>
import { ref } from 'vue'
import { useRouter } from 'vue-router'

import { logout, session } from '../auth/session.js'
import PageHeader from '../components/PageHeader.vue'
import PushBanner from '../components/PushBanner.vue'
import ThemeToggle from '../components/ThemeToggle.vue'

// 마이페이지(C12): 내 정보, 기기 알림 켜기(NOTI-01), 화면 테마, 로그아웃(AUTH-03).
const router = useRouter()
const error = ref('')
const busy = ref(false)

async function onLogout() {
  busy.value = true
  error.value = ''
  try {
    await logout()
    router.replace({ name: 'login' })
  } catch (failure) {
    error.value = failure.message
  } finally {
    busy.value = false
  }
}
</script>

<template>
  <div class="me">
    <PageHeader title="내 정보" back="/" />
    <main class="me__main">
      <div class="me__profile">
        <span class="me__avatar">{{
          session.user?.nickname?.slice(0, 1)
        }}</span>
        <div>
          <strong>{{ session.user?.nickname }}</strong>
          <p class="qk-muted">Google 계정으로 로그인</p>
        </div>
      </div>
      <PushBanner class="me__push" />
      <div class="me__row">
        <span>화면 테마</span>
        <ThemeToggle />
      </div>
      <div class="me__spacer" />
      <p v-if="error" class="qk-error" role="alert">{{ error }}</p>
      <button
        class="qk-btn qk-btn--secondary qk-btn--block"
        :disabled="busy"
        @click="onLogout"
      >
        로그아웃
      </button>
      <p class="qk-muted me__note">로그아웃하면 이 기기의 채팅 연결이 끊겨요</p>
    </main>
  </div>
</template>

<style scoped>
.me {
  flex-grow: 1;
  display: flex;
  flex-direction: column;
}

.me__main {
  flex-grow: 1;
  display: flex;
  flex-direction: column;
  gap: 12px;
  padding: 20px 16px 24px;
}

.me__profile {
  display: flex;
  align-items: center;
  gap: 14px;
  padding: 4px 4px 12px;
}

.me__profile strong {
  font-size: 19px;
}

.me__profile p {
  margin: 3px 0 0;
  font-size: 13px;
}

.me__avatar {
  width: 56px;
  height: 56px;
  display: flex;
  align-items: center;
  justify-content: center;
  border-radius: 50%;
  background: var(--qk-secondary-bg);
  color: var(--qk-text-sub);
  font-size: 20px;
  font-weight: 700;
}

.me__push {
  margin: 0;
}

.me__row {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  padding: 12px 16px;
  border-radius: var(--qk-radius);
  background: var(--qk-surface);
  font-size: 15px;
  font-weight: 600;
}

.me__spacer {
  flex-grow: 1;
}

.me__note {
  margin: 0;
  font-size: 13px;
  text-align: center;
}
</style>
