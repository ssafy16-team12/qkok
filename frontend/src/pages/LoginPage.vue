<script setup>
import { useRoute } from 'vue-router'

import { startLogin } from '../auth/session.js'
import KokScene from '../components/KokScene.vue'

const route = useRoute()

function login() {
  startLogin(
    typeof route.query.next === 'string' ? route.query.next : undefined,
  )
}
</script>
<template>
  <div class="login qk-screen">
    <main class="qk-stage">
      <h1>큐콕</h1>
      <p>방송은 보던 곳에서,<br />질문과 경품은 여기서.</p>
      <KokScene scene="login" />
    </main>
    <footer class="qk-sheet">
      <p v-if="route.query.failed" class="qk-error" role="alert">
        로그인하지 못했어요. 다시 시도해 주세요.
      </p>
      <p
        v-else-if="route.query.withdrawal === 'unconfirmed'"
        class="qk-error"
        role="alert"
      >
        탈퇴가 끝났는지 확인하지 못했어요. 다시 로그인해 계정이 남아 있는지
        확인해 주세요.
      </p>
      <p v-else-if="route.query.unavailable" class="qk-error" role="alert">
        서버에 연결하지 못했어요. 잠시 뒤 다시 시도해 주세요.
      </p>
      <button class="qk-btn qk-btn--block qk-btn--ink" @click="login">
        <b aria-hidden="true">G</b> Google로 계속하기
      </button>
      <p class="qk-muted login__terms">
        계속하면 이용약관과 개인정보 처리방침에 동의하게 돼요
      </p>
    </footer>
  </div>
</template>
<style scoped>
.login {
  text-align: center;
  background: var(--qk-mint);
}
main {
  display: flex;
  flex-direction: column;
  flex: 1;
  --ground: 21%;
  padding-top: clamp(24px, 6vh, 72px);
}
main:after {
  position: absolute;
  content: '';
  width: 68%;
  aspect-ratio: 1;
  border: 52px solid #d5f3db;
  right: -45%;
  top: -18%;
  border-radius: 50%;
  z-index: -1;
}
h1 {
  font-size: 84px;
  letter-spacing: -0.09em;
  font-weight: 900;
}
main p {
  font-size: 21px;
  font-weight: 700;
  line-height: 1.3;
  margin: 10px 0 8px;
}
.scene {
  aspect-ratio: 390/505;
  margin: auto auto 0;
  max-width: max(260px, 46dvh);
}
footer .qk-btn {
  margin: 4px 0 12px;
}
footer b {
  font-size: 21px;
}
.login__terms {
  font-size: 12px;
}
</style>
