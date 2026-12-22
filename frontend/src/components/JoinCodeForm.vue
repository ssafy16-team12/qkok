<script setup>
import { ref } from 'vue'
import { useRouter } from 'vue-router'

import { CODE_LENGTH, normalizeCode } from '../participant/joinCode.js'

const router = useRouter()
const code = ref('')
function input(event) {
  code.value = normalizeCode(event.target.value)
  event.target.value = code.value
}
function submit() {
  if (code.value.length === CODE_LENGTH)
    router.push({ name: 'join-event', params: { code: code.value } })
}
</script>
<template>
  <form class="join-form" @submit.prevent="submit">
    <label for="join-code">참여 코드가 있나요?</label>
    <input
      id="join-code"
      :value="code"
      autocapitalize="characters"
      spellcheck="false"
      autocomplete="off"
      placeholder="8자리 참여 코드"
      @input="input"
    />
    <button class="qk-btn qk-btn--ink" :disabled="code.length !== CODE_LENGTH">
      입장
    </button>
  </form>
</template>
<style scoped>
.join-form {
  display: grid;
  grid-template-columns: 1fr auto;
  gap: 12px 8px;
  padding: 18px;
  border-radius: 24px;
  background: var(--qk-surface);
  color: var(--qk-text);
}
label {
  grid-column: 1/-1;
  font-size: 19px;
  font-weight: 750;
}
input {
  min-width: 0;
  border: 0;
  background: var(--qk-secondary-bg);
  color: inherit;
  padding: 0 16px;
  border-radius: 16px;
  font-weight: 700;
  letter-spacing: 0.08em;
  font-size: 19px;
}
input::placeholder {
  font-size: 16px;
  letter-spacing: -0.3px;
  font-weight: 500;
}
button:disabled {
  opacity: 0.75;
  background: var(--qk-ink);
  color: white;
}
</style>
