<script setup>
import BellLink from '../components/BellLink.vue'
import { useSessionStore } from '../stores/session.js'

const session = useSessionStore()
</script>

<template>
  <div class="home">
    <header class="home__header">
      <span class="home__brand">큐콕</span>
      <BellLink />
      <RouterLink to="/me" class="home__me" aria-label="내 정보">
        {{ session.user?.nickname?.slice(0, 1) }}
      </RouterLink>
    </header>
    <main class="home__main">
      <h1>
        {{ session.user?.nickname }}님,<br />오늘은 어떤 행사에 참여할까요?
      </h1>
      <RouterLink to="/join" class="home__primary">
        <strong>행사 참여하기</strong>
        <span>방송에서 받은 참여 코드로 입장해요</span>
      </RouterLink>
      <RouterLink :to="{ name: 'host-create' }" class="home__host qk-card">
        <strong>행사 열기</strong>
        <span>호스트가 되어 채팅, 질문, 경품을 운영해요</span>
      </RouterLink>
      <RouterLink to="/me/wins" class="home__row qk-card">
        <span class="qk-chip">당첨</span>
        <span class="home__row-label">내 당첨 보기</span>
      </RouterLink>
      <RouterLink :to="{ name: 'my-events' }" class="home__row qk-card">
        <span class="qk-chip">이력</span>
        <span class="home__row-label">참여한 행사</span>
      </RouterLink>
    </main>
  </div>
</template>

<style scoped>
.home__header {
  height: 56px;
  display: flex;
  align-items: center;
  padding: 0 10px 0 20px;
}

.home__brand {
  flex-grow: 1;
  font-size: 18px;
  font-weight: 700;
}

.home__me {
  width: 34px;
  height: 34px;
  margin-left: 4px;
  display: flex;
  align-items: center;
  justify-content: center;
  border-radius: 50%;
  background: var(--qk-secondary-bg);
  color: var(--qk-text-sub);
  font-size: 14px;
  font-weight: 700;
}

.home__main {
  display: flex;
  flex-direction: column;
  gap: 14px;
  padding: 12px 20px 24px;
}

.home__main h1 {
  margin: 0 0 10px;
  font-size: 24px;
  line-height: 1.35;
}

.home__primary {
  display: flex;
  flex-direction: column;
  gap: 6px;
  padding: 22px 20px;
  border-radius: var(--qk-radius);
  background: var(--qk-accent);
  color: var(--qk-on-accent);
}

.home__primary strong {
  font-size: 20px;
}

.home__primary span {
  font-size: 14px;
  font-weight: 500;
}

.home__host {
  display: flex;
  flex-direction: column;
  gap: 6px;
  padding: 22px 20px;
}

.home__host strong {
  font-size: 20px;
}

.home__host span {
  color: var(--qk-text-sub);
  font-size: 14px;
}

.home__row {
  display: flex;
  align-items: center;
  gap: 12px;
  padding: 16px 20px;
}

.home__row-label {
  font-size: 15px;
  font-weight: 600;
}
</style>
