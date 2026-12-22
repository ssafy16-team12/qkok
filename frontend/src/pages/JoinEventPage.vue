<script setup>
import { onMounted, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'

import { ApiError } from '../api/http.js'
import { startLogin } from '../auth/session.js'
import PageHeader from '../components/PageHeader.vue'
import QkokLogo from '../components/QkokLogo.vue'
import { isCode } from '../participant/joinCode.js'
import { useMyEventsStore } from '../stores/myEvents.js'
import { useSessionStore } from '../stores/session.js'

// 참여 코드로 행사를 확인하고 입장한다(ROOM-02, ROOM-05).
const route = useRoute()
const router = useRouter()
const session = useSessionStore()
const myEvents = useMyEventsStore()
const code = String(route.params.code ?? '')
const event = ref(null)
const error = ref('')
const joining = ref(false)

onMounted(async () => {
  if (!isCode(code)) {
    error.value = '참여 코드가 올바르지 않아요.'
    return
  }
  try {
    event.value = await myEvents.findByCode(code)
  } catch (failure) {
    error.value =
      failure instanceof ApiError && failure.status === 404
        ? '이 코드로 열린 행사를 찾지 못했어요. 코드를 다시 확인해 주세요.'
        : failure.message
  }
})

async function join() {
  if (!session.user) {
    startLogin(route.fullPath)
    return
  }
  joining.value = true
  error.value = ''
  try {
    const joined = await myEvents.join(event.value.id)
    router.replace({ name: 'room', params: { eventId: joined.id } })
  } catch (failure) {
    error.value =
      failure instanceof ApiError && failure.code === 'INVALID_STATE'
        ? '이미 끝난 행사예요.'
        : failure.message
  } finally {
    joining.value = false
  }
}
</script>

<template>
  <div class="join">
    <PageHeader back="/join" />
    <main class="join__main">
      <span class="join__ring">
        <span class="join__mark"
          ><QkokLogo :size="62" background="var(--qk-line)"
        /></span>
      </span>
      <template v-if="event">
        <span v-if="event.status === 'LIVE'" class="join__live">LIVE</span>
        <span v-else-if="event.status === 'SCHEDULED'" class="qk-chip"
          >시작 전</span
        >
        <span v-else class="join__ended">종료</span>
        <h1>{{ event.title }}</h1>
      </template>
      <p v-if="error" class="qk-error" role="alert">{{ error }}</p>
    </main>
    <footer class="join__footer">
      <template v-if="event && event.status !== 'ENDED'">
        <button
          v-if="session.user"
          class="qk-btn qk-btn--block"
          :disabled="joining"
          @click="join"
        >
          입장하기
        </button>
        <template v-else>
          <button class="qk-btn qk-btn--block join__google" @click="join">
            Google로 로그인하고 입장
          </button>
          <p class="qk-muted join__hint">
            처음이면 닉네임이 자동으로 만들어져요.
          </p>
        </template>
      </template>
      <RouterLink
        v-else
        to="/join"
        class="qk-btn qk-btn--secondary qk-btn--block"
      >
        다른 코드 입력
      </RouterLink>
    </footer>
  </div>
</template>

<style scoped>
.join {
  flex-grow: 1;
  display: flex;
  flex-direction: column;
}

.join__main {
  flex-grow: 1;
  display: flex;
  flex-direction: column;
  align-items: center;
  justify-content: center;
  gap: 18px;
  padding: 0 20px;
  text-align: center;
}

.join__main h1 {
  margin: 0;
  font-size: 27px;
  line-height: 1.35;
}

.join__ring {
  width: 112px;
  height: 112px;
  padding: 4px;
  border-radius: 50%;
  background: conic-gradient(
    var(--qk-ring-a),
    var(--qk-ring-b),
    var(--qk-ring-a)
  );
}

.join__mark {
  width: 100%;
  height: 100%;
  display: flex;
  align-items: center;
  justify-content: center;
  border: 4px solid var(--qk-bg);
  border-radius: 50%;
  background: var(--qk-line);
}

.join__live {
  padding: 3px 8px;
  border-radius: 4px;
  background: var(--qk-accent);
  color: var(--qk-on-accent);
  font-size: 12px;
  font-weight: 700;
}

.join__ended {
  padding: 3px 8px;
  border-radius: 4px;
  background: var(--qk-secondary-bg);
  color: var(--qk-text-muted);
  font-size: 12px;
  font-weight: 700;
}

.join__footer {
  display: flex;
  flex-direction: column;
  gap: 12px;
  padding: 0 20px 24px;
}

/* Google 로그인 버튼은 두 모드 모두 흰 바탕에 짙은 글자로 둔다(LoginPage와 같다). */
.join__google {
  background: #ffffff;
  color: #1f1f1f;
  border: 1px solid var(--qk-line);
}

.join__hint {
  margin: 0;
  font-size: 13px;
  text-align: center;
}
</style>
