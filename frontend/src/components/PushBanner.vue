<script setup>
import { onMounted, ref } from 'vue'

import ActionSheet from '../components/ActionSheet.vue'
import KokArt from '../components/KokArt.vue'
import KokScene from '../components/KokScene.vue'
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

const guide = ref(false)
</script>
<template>
  <div v-if="state && state !== PUSH_STATE.ON" class="push" role="status">
    <KokArt name="bell" motion="float" :size="52" /><template
      v-if="state === PUSH_STATE.OFF"
    >
      <span class="push__text">
        기기 알림이 꺼져 있어요. 당첨 소식을 바로 받으려면 켜 주세요
      </span>
      <button class="qk-btn qk-btn--ink" :disabled="busy" @click="turnOn">
        켜기
      </button>
    </template>
    <span v-else-if="state === PUSH_STATE.DENIED" class="push__text">
      알림이 차단되어 있어요. 브라우저 설정에서 큐콕 알림을 허용해 주세요
    </span>
    <template v-else-if="state === PUSH_STATE.IOS_NEEDS_HOME">
      <span>아이폰에서 기기 알림을 받아보세요</span>
      <button class="qk-btn qk-btn--ink" @click="guide = true">
        방법 보기
      </button>
      <ActionSheet
        v-if="guide"
        aria-label="아이폰 알림 설정"
        @dismiss="guide = false"
      >
        <div class="qk-stage"><KokScene scene="push" /></div>
        <h2>홈 화면에 큐콕 추가하기</h2>
        <ol>
          <li>Safari에서 공유 버튼을 눌러요.</li>
          <li>‘홈 화면에 추가’를 선택해요.</li>
          <li>홈 화면에서 큐콕을 열고 알림을 켜 주세요.</li>
        </ol>
        <p class="qk-muted">iOS 16.4 이상에서 사용할 수 있어요.</p>
        <button class="qk-btn qk-btn--ink qk-btn--block" @click="guide = false">
          확인
        </button>
      </ActionSheet></template
    ><span v-else class="push__text">
      이 브라우저는 기기 알림을 지원하지 않아요. 알림 목록에서 확인해 주세요
    </span>
    <p v-if="error" class="qk-error push__error" role="alert">{{ error }}</p>
  </div>
</template>
<style scoped>
.push {
  display: flex;
  align-items: center;
  gap: 8px;
  flex-wrap: wrap;
  background: var(--qk-mint);
  color: var(--qk-ink);
  border-radius: 20px;
  padding: 14px;
  font-size: 15px;
  line-height: 1.45;
  font-weight: 600;
}
.push > span:not(.kok) {
  flex: 1;
}
.push > button {
  min-height: 44px;
  padding: 0 14px;
  font-size: 14px;
}
.push__error {
  width: 100%;
  color: var(--qk-live);
}
.qk-stage {
  border-radius: 22px;
}
.scene {
  aspect-ratio: 390/210;
}
h2,
li,
.qk-btn--block {
  margin-top: 14px;
}
</style>
