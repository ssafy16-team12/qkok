<script setup>
import { computed, ref } from 'vue'
import { useRouter } from 'vue-router'

import PageHeader from '../components/PageHeader.vue'
import { CODE_LENGTH, normalizeCode } from '../participant/joinCode.js'

const router = useRouter()
const code = ref('')
const ready = computed(() => code.value.length === CODE_LENGTH)

function onInput(event) {
  code.value = normalizeCode(event.target.value)
  event.target.value = code.value
}

function submit() {
  if (ready.value) {
    router.push({ name: 'join-event', params: { code: code.value } })
  }
}
</script>

<template>
  <div class="code-page">
    <PageHeader back="/" />
    <form class="code-page__main" @submit.prevent="submit">
      <div class="code-page__copy">
        <h1>참여 코드를<br />입력해 주세요</h1>
        <p class="qk-muted">방송 화면이나 설명란에 있는 8자리 코드예요</p>
      </div>
      <label for="join-code" class="code-page__label">참여 코드</label>
      <input
        id="join-code"
        class="code-page__input"
        :value="code"
        :maxlength="CODE_LENGTH"
        inputmode="text"
        autocomplete="off"
        autocapitalize="characters"
        spellcheck="false"
        placeholder="KJ7Q29XA"
        @input="onInput"
      />
      <div class="code-page__spacer" />
      <button class="qk-btn qk-btn--block" :disabled="!ready">다음</button>
    </form>
  </div>
</template>

<style scoped>
.code-page {
  flex-grow: 1;
  display: flex;
  flex-direction: column;
}

.code-page__main {
  flex-grow: 1;
  display: flex;
  flex-direction: column;
  gap: 12px;
  padding: 20px 20px 24px;
}

.code-page__copy h1 {
  margin: 0 0 8px;
  font-size: 27px;
  line-height: 1.35;
}

.code-page__copy p {
  margin: 0 0 16px;
  font-size: 15px;
}

.code-page__label {
  color: var(--qk-text-sub);
  font-size: 13px;
}

.code-page__input {
  height: 60px;
  padding: 0 16px;
  border: 1px solid var(--qk-accent-text);
  border-radius: var(--qk-radius);
  background: var(--qk-surface);
  color: var(--qk-text);
  font: inherit;
  font-size: 26px;
  font-weight: 700;
  letter-spacing: 6px;
  text-align: center;
}

.code-page__input::placeholder {
  color: var(--qk-text-muted);
}

.code-page__spacer {
  flex-grow: 1;
}
</style>
