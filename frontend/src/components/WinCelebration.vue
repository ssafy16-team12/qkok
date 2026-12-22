<script setup>
import { onMounted, ref } from 'vue'

import KokScene from './KokScene.vue'

defineProps({ win: { type: Object, required: true } })
defineEmits(['dismiss'])
const dialog = ref(null)
onMounted(() => dialog.value.showModal())
</script>
<template>
  <dialog ref="dialog" aria-labelledby="winner-title" @close="$emit('dismiss')">
    <div class="celebration">
      <main class="qk-stage qk-stage--green">
        <button class="close" aria-label="닫기" @click="dialog.close()">
          ×
        </button>
        <h1 id="winner-title">축하해요!<strong>당첨</strong></h1>
        <div v-for="n in 3" :key="n" class="burst" aria-hidden="true">
          <i
            v-for="i in 18"
            :key="i"
            :style="{ '--angle': i * 20 + 'deg' }"
          ></i>
        </div>
        <KokScene scene="win" :prize="win.prizeName" />
      </main>
      <section class="qk-sheet">
        <h2>{{ win.prizeName }}</h2>
        <p class="qk-caption">
          {{ win.eventTitle }} · {{ win.winRank }}번째 당첨
        </p>
        <p v-if="win.couponExpiresAt" class="qk-caption">
          {{ new Date(win.couponExpiresAt).toLocaleDateString('ko-KR') }}까지
          사용
        </p>
        <RouterLink
          class="qk-btn qk-btn--ink qk-btn--block"
          :to="{ name: 'my-wins', query: { winnerId: win.winnerId } }"
          @click="$emit('dismiss')"
          >{{
            win.status === 'COUPON_PENDING' ? '당첨함 보기' : '쿠폰 열기'
          }}</RouterLink
        >
        <button
          class="qk-btn qk-btn--secondary qk-btn--block"
          @click="dialog.close()"
        >
          채팅으로 돌아가기
        </button>
      </section>
    </div>
  </dialog>
</template>
<style scoped>
dialog {
  max-width: 480px;
  width: 100%;
  height: 100dvh;
  max-height: 100dvh;
  border: none;
  padding: 0;
  background: var(--qk-green);
  color: var(--qk-text);
  text-align: center;
}
dialog::backdrop {
  background: #0a1816a8;
}
.celebration,
main {
  display: flex;
  flex-direction: column;
  min-height: 100%;
}
main {
  flex: 1;
  padding-bottom: 28px;
  min-height: auto;
}
.close {
  background: transparent;
  font-size: 30px;
  align-self: flex-end;
  width: 52px;
  height: 52px;
  border: none;
}
h1 {
  margin: auto 0;
  font-size: 21px;
  animation: appear 0.48s ease-out;
}
strong {
  display: block;
  font-size: 92px;
  font-weight: 900;
  letter-spacing: -0.075em;
}
h2 {
  font-size: 28px;
}
.scene {
  aspect-ratio: 390/300;
  margin-top: 28px;
}
.burst {
  position: absolute;
  left: 14%;
  top: 36%;
  pointer-events: none;
  --delay: 0s;
}
.burst:nth-of-type(2) {
  left: 81%;
  top: 18%;
  --delay: 0.26s;
}
.burst:nth-of-type(3) {
  left: 72%;
  top: 56%;
  --delay: 0.52s;
}
i {
  position: absolute;
  --distance: -136px;
  background: white;
  width: 6px;
  height: 16px;
  opacity: 0;
  animation: burst 1.2s var(--delay) ease-out 2;
}
i:nth-child(odd) {
  --distance: -94px;
  background: var(--qk-yellow);
  border-radius: 8px;
}
i:nth-child(3n) {
  --distance: -160px;
  background: var(--qk-forest);
  height: 10px;
}
@keyframes burst {
  0% {
    transform: rotate(var(--angle)) translateY(0);
    opacity: 0;
  }
  12%,
  60% {
    opacity: 1;
  }
  100% {
    transform: translateY(65px) rotate(var(--angle))
      translateY(var(--distance, -138px)) rotate(175deg);
    opacity: 0;
  }
}
@keyframes appear {
  0% {
    transform: scale(0.4);
  }
  70% {
    transform: scale(1.1);
  }
}
</style>
