<script setup>
import { onMounted, ref } from 'vue'

import { PUSH_STATE, enablePush, pushState } from '../notify/push.js'

// 기기 알림 안내(C11 상단, C12). 켜져 있으면 보이지 않는다.
const state = ref(null)
const busy = ref(false)
const error = ref('')

onMounted(async () => {
  state.value = await pushState().catch(() => PUSH_STATE.UNSUPPORTED)
})

async function turnOn() {
  busy.value = true
  error.value = ''
  try {
    state.value = await enablePush()
  } catch (failure) {
    error.value = failure.message || '알림을 켜지 못했어요.'
  } finally {
    busy.value = false
  }
}
</script>

<template>
  <div v-if="state && state !== PUSH_STATE.ON" class="push" role="status">
    <template v-if="state === PUSH_STATE.OFF">
      <span class="push__text">
        기기 알림이 꺼져 있어요. 당첨 소식을 바로 받으려면 켜 주세요
      </span>
      <button class="push__button" :disabled="busy" @click="turnOn">
        켜기
      </button>
    </template>
    <span v-else-if="state === PUSH_STATE.DENIED" class="push__text">
      알림이 차단되어 있어요. 브라우저 설정에서 큐콕 알림을 허용해 주세요
    </span>
    <span v-else-if="state === PUSH_STATE.IOS_NEEDS_HOME" class="push__text">
      아이폰은 Safari 공유 버튼으로 홈 화면에 추가한 뒤 열어야 알림을 받을 수
      있어요 (iOS 16.4 이상)
    </span>
    <span v-else class="push__text">
      이 브라우저는 기기 알림을 지원하지 않아요. 알림 목록에서 확인해 주세요
    </span>
    <p v-if="error" class="qk-error push__error" role="alert">{{ error }}</p>
  </div>
</template>

<style scoped>
/* 알림 안내는 시안대로 두 모드 모두 보라 카드로 둔다. */
.push {
  margin: 12px 16px 4px;
  padding: 10px 12px 10px 14px;
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 10px;
  border-radius: var(--qk-radius);
  background: #1d1a33;
}

.push__text {
  flex: 1 1 200px;
  color: #c9c3fa;
  font-size: 14px;
  line-height: 1.4;
}

.push__button {
  height: 34px;
  flex-shrink: 0;
  padding: 0 12px;
  border: 0;
  border-radius: 4px;
  background: #6456dc;
  color: #ffffff;
  font: inherit;
  font-size: 14px;
  font-weight: 500;
}

.push__error {
  flex-basis: 100%;
  margin: 0;
  font-size: 13px;
}
</style>
