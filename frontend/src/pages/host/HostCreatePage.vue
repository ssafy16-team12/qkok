<script setup>
import { computed, ref } from 'vue'
import { useRouter } from 'vue-router'

import KokScene from '../../components/KokScene.vue'
import HostHeader from '../../components/host/HostHeader.vue'
import { errorMessage } from '../../host/event.js'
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
    router.replace({ name: 'host-event', params: { eventId: created.id } })
  } catch (failure) {
    error.value = errorMessage(failure)
  } finally {
    submitting.value = false
  }
}
</script>
<template>
  <div class="qk-screen">
    <div class="qk-stage qk-stage--green">
      <HostHeader :back="{ name: 'home' }" :bordered="false" />
      <h1 class="qk-stage__title">어떤 행사를<br />열까요?</h1>
      <KokScene scene="create" />
    </div>
    <form class="qk-sheet" @submit.prevent="create">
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
        class="qk-btn qk-btn--ink qk-btn--block"
        type="submit"
        :disabled="!valid || submitting"
      >
        {{ submitting ? '만드는 중…' : '행사 만들기' }}
      </button>
    </form>
  </div>
</template>
<style scoped>
.qk-stage {
  display: flex;
  flex: 1;
  flex-direction: column;
}
.scene {
  aspect-ratio: 390/264;
  margin-top: auto;
}
form {
  display: grid;
  gap: 14px;
}
</style>
