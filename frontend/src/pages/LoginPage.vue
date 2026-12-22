<script setup>
import { useRoute } from 'vue-router'

import { startLogin } from '../auth/session.js'
import QkokLogo from '../components/QkokLogo.vue'

const route = useRoute()

function login() {
  startLogin(
    typeof route.query.next === 'string' ? route.query.next : undefined,
  )
}
</script>

<template>
  <div class="login">
    <header class="login__header">큐콕</header>
    <main class="login__main">
      <span class="login__ring">
        <span class="login__mark">
          <QkokLogo :size="62" background="var(--qk-line)" />
        </span>
      </span>
      <div class="login__copy">
        <h1>방송은 보던 곳에서,<br />참여는 큐콕에서</h1>
        <p class="qk-muted">채팅하고, 질문하고, 경품에 응모하세요</p>
      </div>
    </main>
    <footer class="login__footer">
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
      <button class="qk-btn qk-btn--block login__google" @click="login">
        Google로 계속하기
      </button>
      <p class="qk-muted login__terms">
        계속하면 이용약관과 개인정보 처리방침에 동의하게 돼요
      </p>
    </footer>
  </div>
</template>

<style scoped>
.login {
  flex-grow: 1;
  display: flex;
  flex-direction: column;
  padding: 0 20px 24px;
}

.login__header {
  height: 56px;
  display: flex;
  align-items: center;
  font-size: 18px;
  font-weight: 700;
}

.login__main {
  flex-grow: 1;
  display: flex;
  flex-direction: column;
  align-items: center;
  justify-content: center;
  gap: 22px;
  text-align: center;
}

.login__ring {
  width: 112px;
  height: 112px;
  padding: 4px;
  border-radius: 50%;
  background: conic-gradient(
    var(--qk-ring-a),
    var(--qk-ring-b),
    var(--qk-ring-a)
  );
}

.login__mark {
  width: 100%;
  height: 100%;
  display: flex;
  align-items: center;
  justify-content: center;
  border: 4px solid var(--qk-bg);
  border-radius: 50%;
  background: var(--qk-line);
}

.login__copy h1 {
  margin: 0 0 10px;
  font-size: 27px;
  line-height: 1.35;
}

.login__copy p {
  margin: 0;
  font-size: 15px;
}

.login__footer {
  display: flex;
  flex-direction: column;
  gap: 12px;
  text-align: center;
}

/* Google 로그인 버튼은 두 모드 모두 흰 바탕에 짙은 글자로 둔다. */
.login__google {
  background: #ffffff;
  color: #1f1f1f;
  border: 1px solid var(--qk-line);
}

.login__terms {
  margin: 0;
  font-size: 13px;
}
</style>
