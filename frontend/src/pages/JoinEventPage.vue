<script setup>
import { onMounted, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'

import { ApiError } from '../api/http.js'
import { startLogin } from '../auth/session.js'
import JoinCodeForm from '../components/JoinCodeForm.vue'
import KokArt from '../components/KokArt.vue'
import KokScene from '../components/KokScene.vue'
import PageHeader from '../components/PageHeader.vue'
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
  <div class="qk-screen">
    <main class="qk-stage" :class="{ 'qk-stage--green': event }">
      <PageHeader back="/join" />
      <template v-if="event">
        <div class="label">
          <span v-if="event.status === 'LIVE'" class="qk-live">LIVE</span
          ><strong v-else>{{
            event.status === 'SCHEDULED' ? '시작 전' : '종료'
          }}</strong>
        </div>
        <h1 class="qk-stage__title">{{ event.title }}</h1>
        <KokScene scene="join" />
      </template>
      <template v-else-if="error">
        <h1 class="qk-stage__title">행사에 들어갈 수<br />없어요</h1>
        <KokArt name="error" size="74%" motion="nod" />
      </template>
      <p v-else role="status">행사를 찾고 있어요…</p>
    </main>
    <footer class="qk-sheet">
      <p v-if="error" class="qk-error" role="alert">{{ error }}</p>
      <JoinCodeForm v-if="!event && error" />
      <template v-if="event">
        <div class="qk-row"><KokArt name="kok" />채팅으로 질문을 남겨요</div>
        <div class="qk-row">
          <KokArt name="gift" />응모 중에 채팅하면 경품에 응모돼요
        </div>
        <div class="qk-row">
          <KokArt name="bell" />당첨 소식은 알림에서 확인해요
        </div>

        <template v-if="event.status !== 'ENDED'">
          <button
            v-if="session.user"
            class="qk-btn qk-btn--ink qk-btn--block"
            :disabled="joining"
            @click="join"
          >
            입장하기
          </button>
          <template v-else>
            <button
              class="qk-btn qk-btn--ink qk-btn--block join__google"
              @click="join"
            >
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
      </template>
    </footer>
  </div>
</template>
<style scoped>
main {
  flex: 1;
  display: flex;
  flex-direction: column;
  padding-bottom: 28px;
}
.label,
main p {
  margin: 12px 24px;
}
.scene {
  aspect-ratio: 390/240;
  margin-top: auto;
}
main .kok {
  margin: auto auto 0;
}
footer p {
  text-align: center;
  margin: 12px 0;
}
</style>
