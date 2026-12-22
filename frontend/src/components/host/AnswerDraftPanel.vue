<script setup>
import { computed, ref } from 'vue'

import { hostApi } from '../../host/api.js'
import { errorMessage } from '../../host/event.js'
import KokScene from '../KokScene.vue'

// F1310 AI 답변 초안. 호스트가 지시문을 적고 요청하면 서버가 AI로 초안을 만들어 돌려준다.
const MAX_INSTRUCTION = 300

const props = defineProps({
  groupId: { type: Number, required: true },
  disabled: { type: Boolean, default: false },
})

const instruction = ref('')
const loading = ref(false)
const error = ref('')
const result = ref(null)
const length = computed(() => [...instruction.value.trim()].length)
const inputId = computed(() => `draft-instruction-${props.groupId}`)

async function create() {
  if (loading.value || length.value > MAX_INSTRUCTION) {
    return
  }
  loading.value = true
  error.value = ''
  try {
    result.value = await hostApi.createAnswerDraft(
      props.groupId,
      instruction.value.trim(),
    )
  } catch (failure) {
    error.value = errorMessage(failure)
  } finally {
    loading.value = false
  }
}
</script>
<template>
  <form class="draft" @submit.prevent="create">
    <header class="qk-stage">
      <h2>AI 답변 초안</h2>
      <KokScene scene="draft" />
    </header>
    <div class="host-field">
      <label :for="inputId">AI에게 요청할 내용 (선택)</label>
      <textarea
        :id="inputId"
        v-model="instruction"
        class="host-input draft__input"
        rows="2"
        :maxlength="MAX_INSTRUCTION"
        placeholder="예: 30초 안에 말할 수 있게 짧게"
      />
      <span class="host-field__count"
        >{{ length }} / {{ MAX_INSTRUCTION }}</span
      >
    </div>
    <button
      class="qk-btn qk-btn--ink qk-btn--block"
      :disabled="loading || disabled"
    >
      {{ loading ? '초안을 만드는 중…' : 'AI 답변 초안 만들기' }}
    </button>
    <p class="draft__status" aria-live="polite">
      <span v-if="loading" class="qk-muted"
        >AI가 답변 초안을 쓰고 있어요. 최대 20초쯤 걸릴 수 있어요</span
      >
    </p>
    <p v-if="error" class="qk-error" role="alert">{{ error }}</p>
    <div v-if="result" class="draft__result">
      <span class="draft__label">답변 초안</span>
      <p class="draft__text">{{ result.draft }}</p>
      <span v-if="!result.saved" class="qk-muted draft__warn"
        >초안 기록은 저장하지 못했어요. 초안은 그대로 써도 돼요</span
      >
    </div>
  </form>
</template>

<style scoped>
.draft {
  display: flex;
  flex-direction: column;
  gap: 10px;
  margin-top: 4px;
  background: var(--qk-surface);
  color: var(--qk-text);
  border-radius: 20px;
  padding: 14px;
}

.draft__input {
  resize: vertical;
  min-height: 86px;
  padding: 12px;
  font: inherit;
  line-height: 1.45;
}

.draft__status {
  margin: 0;
  font-size: 13px;
}

.draft__status:empty {
  display: none;
}

.draft__result {
  display: flex;
  flex-direction: column;
  gap: 6px;
  padding: 12px 14px;
  border-radius: 8px;
  background: var(--qk-surface-low);
}

.draft__label {
  font-size: 12px;
  font-weight: 600;
  color: var(--qk-text-sub);
}

.draft__text {
  margin: 0;
  font-size: 17px;
  line-height: 1.55;
  white-space: pre-wrap;
}

.draft__warn {
  font-size: 12px;
}

header {
  border-radius: 18px;
}
.scene {
  aspect-ratio: 390/154;
}
h2 {
  position: absolute;
  top: 16px;
  left: 16px;
  width: 47%;
  font-size: 21px;
}
</style>
