<script setup>
import { computed, onMounted, ref } from 'vue'

import BellLink from '../components/BellLink.vue'
import BottomNav from '../components/BottomNav.vue'
import EventCard from '../components/EventCard.vue'
import JoinCodeForm from '../components/JoinCodeForm.vue'
import KokArt from '../components/KokArt.vue'
import { currentEvent } from '../participant/myEvents.js'
import { useMyEventsStore } from '../stores/myEvents.js'
import { useWinsStore } from '../stores/wins.js'

const wins = useWinsStore()
const history = useMyEventsStore()
const unclaimed = computed(() =>
  wins.all?.filter((win) => win.status === 'ASSIGNED'),
)
const error = ref('')
onMounted(async () => {
  try {
    await Promise.all([history.load(), wins.load()])
  } catch {
    error.value = '최근 기록을 새로 불러오지 못했어요.'
  }
})
</script>
<template>
  <div class="qk-screen">
    <header>
      <h1>큐콕</h1>
      <BellLink />
    </header>
    <main class="qk-stack">
      <JoinCodeForm />
      <p v-if="error" class="qk-error" role="status">{{ error }}</p>
      <EventCard :event="currentEvent(history.events)" />
      <div class="stats">
        <RouterLink class="qk-card" to="/me/wins"
          >안 받은 쿠폰<strong>{{ unclaimed?.length ?? '–' }}</strong
          ><KokArt :prize="unclaimed?.[0]?.prizeName" :size="82"
        /></RouterLink>
        <RouterLink class="qk-card" to="/me/events"
          >참여한 행사<strong>{{
            history.events?.length === 50
              ? '50+'
              : (history.events?.length ?? '–')
          }}</strong
          ><KokArt name="ticket" :size="82"
        /></RouterLink>
      </div>
      <RouterLink class="qk-row qk-card" :to="{ name: 'host-create' }"
        ><KokArt name="host" :size="62" />
        <div>
          내가 행사 열기<small>질문과 경품을 직접 관리해요</small>
        </div></RouterLink
      >
    </main>
    <BottomNav />
  </div>
</template>
<style scoped>
header {
  display: flex;
  justify-content: space-between;
  align-items: center;
  height: 56px;
  padding: 0 12px 0 20px;
}
h1 {
  font-weight: 900;
  letter-spacing: -0.08em;
  font-size: 26px;
}
.stats {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: 12px;
}
.stats a {
  position: relative;
  overflow: hidden;
  font-size: 16px;
  font-weight: 700;
  height: 124px;
}
.stats strong {
  display: block;
  font-size: 36px;
  letter-spacing: -0.06em;
  margin-top: 4px;
  position: relative;
  z-index: 1;
}
.stats .kok {
  position: absolute;
  right: 0;
  bottom: 0;
  max-width: 50%;
}
.qk-row {
  padding: 8px 14px;
}
</style>
