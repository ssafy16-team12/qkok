<script setup>
import { computed, ref } from 'vue'
import { useRouter } from 'vue-router'

import HostHeader from '../../components/host/HostHeader.vue'
import { errorMessage } from '../../host/event.js'
import { rememberJoinCode } from '../../host/joinCodes.js'
import { useHostEventStore } from '../../stores/hostEvent.js'

// C15 행사 개설(ROOM-01)
const MAX_TITLE = 200

const router = useRouter()
const hostEvents = useHostEventStore()
const title = ref('')
const error = ref('')
const submitting = ref(false)

const length = computed(() => [...title.value.trim()].length)
const valid = computed(() => length.value >= 1 && length.value <= MAX_TITLE)

async function create() {
  if (!valid.value || submitting.value) {
    return
  }
  submitting.value = true
  error.value = ''
  try {
    const created = await hostEvents.create(title.value.trim())
    rememberJoinCode(created.id, created.joinCode)
    router.replace({ name: 'host-event', params: { eventId: created.id } })
  } catch (failure) {
    error.value = errorMessage(failure)
  } finally {
    submitting.value = false
  }
}
</script>

<template>
  <div class="host-page">
    <HostHeader :back="{ name: 'home' }" :bordered="false" />
    <form class="create" @submit.prevent="create">
      <div class="create__intro">
        <h1>어떤 행사를<br />열까요?</h1>
        <span class="qk-muted">시청자에게 보여 줄 행사 이름이에요</span>
      </div>
      <div class="host-field">
        <label for="event-title">행사 제목</label>
        <input
          id="event-title"
          v-model="title"
          class="host-input"
          :class="{ 'host-input--focus': length > 0 }"
          maxlength="200"
          autocomplete="off"
          placeholder="예: SSAFY 12팀 데모데이"
        />
        <span class="host-field__count">{{ length }} / {{ MAX_TITLE }}</span>
      </div>
      <div class="host-note">
        <strong>만들면 바로 생겨요</strong>
        <span
          >8자리 참여 코드<br />행사는 준비 중 상태로 만들어지고, 시작 버튼을
          눌러야 채팅이 열려요</span
        >
      </div>
      <p v-if="error" class="qk-error" role="alert">{{ error }}</p>
      <div class="host-spacer" />
      <button
        class="qk-btn qk-btn--block"
        type="submit"
        :disabled="!valid || submitting"
      >
        {{ submitting ? '만드는 중…' : '행사 만들기' }}
      </button>
    </form>
  </div>
</template>

<style scoped>
.create {
  flex-grow: 1;
  display: flex;
  flex-direction: column;
  gap: 28px;
  padding: 12px 20px 24px;
}

.create__intro {
  display: flex;
  flex-direction: column;
  gap: 8px;
}

.create__intro h1 {
  margin: 0;
  font-size: 27px;
  font-weight: 700;
  letter-spacing: -0.5px;
  line-height: 1.35;
}

.create__intro span {
  font-size: 15px;
}
</style>
