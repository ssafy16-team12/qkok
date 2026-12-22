<script setup>
import { storeToRefs } from 'pinia'
import { onMounted, ref } from 'vue'

import BottomNav from '../components/BottomNav.vue'
import EventCard from '../components/EventCard.vue'
import KokArt from '../components/KokArt.vue'
import PageHeader from '../components/PageHeader.vue'
import { useMyEventsStore } from '../stores/myEvents.js'

// 참여한 행사(ROOM-05 재방문): 입장한 행사를 최근 입장 순으로 보이고, 행사방과 경품 현황으로 보낸다.
const myEvents = useMyEventsStore()
const { events } = storeToRefs(myEvents)
const error = ref('')

// 전에 읽은 목록이 있으면 먼저 보이고 새로 읽어 바꾼다.
onMounted(async () => {
  try {
    await myEvents.load()
  } catch (failure) {
    error.value = failure.message
  }
})

function dateText(value) {
  // 같은 날 같은 제목의 행사도 구분되도록 시각까지 보인다.
  return new Date(value).toLocaleString('ko-KR', {
    month: 'long',
    day: 'numeric',
    hour: 'numeric',
    minute: '2-digit',
  })
}

import { computed } from 'vue'
import { currentEvent } from '../participant/myEvents.js'
const current = computed(() => currentEvent(events.value))
const others = computed(() =>
  events.value?.filter((item) => item !== current.value),
)
</script>
<template>
  <div class="qk-screen">
    <PageHeader title="참여한 행사" back="/" />
    <main class="qk-stack">
      <p v-if="error" class="qk-error" role="alert">{{ error }}</p>
      <p v-if="events && events.length === 0" class="qk-muted events__empty">
        <KokArt name="empty" :size="160" /><br />아직 참여한 행사가 없어요.
      </p>
      <EventCard v-if="current" :event="current" history>
        <p>
          {{ dateText(current.joinedAt) }} 입장 ·
          <RouterLink :to="current.board"><u>경품 현황</u></RouterLink>
        </p>
      </EventCard>
      <article
        v-for="event in others"
        :key="event.id"
        class="qk-card events__card"
      >
        <RouterLink :to="event.open" class="events__open">
          <span class="events__tags">
            <span
              class="events__status"
              :class="{ 'events__status--live': event.live }"
            >
              {{ event.statusLabel }}
            </span>
            <span v-if="event.host" class="events__host">내가 연 행사</span>
          </span>
          <strong class="events__title">{{ event.title }}</strong>
          <span class="qk-muted events__meta">
            {{ dateText(event.joinedAt) }} 입장
          </span>
        </RouterLink>
        <RouterLink
          :to="event.board"
          class="qk-btn qk-btn--secondary events__board"
        >
          경품 현황
        </RouterLink>
      </article>
      <p v-if="events?.length" class="qk-muted events__note">
        최근 입장한 행사 50개까지 보여요
      </p>
    </main>
    <BottomNav />
  </div>
</template>
<style scoped>
article p {
  font-size: 14px;
  font-weight: 600;
  position: relative;
  z-index: 1;
}
.events__card {
  display: flex;
  align-items: center;
  gap: 8px;
}
.events__open {
  flex: 1;
  min-width: 0;
  display: grid;
  gap: 6px;
}
.events__tags {
  display: flex;
  gap: 6px;
  font-size: 13px;
  font-weight: 650;
  color: var(--qk-text-muted);
}
.events__status--live {
  color: var(--qk-danger);
}
.events__title {
  font-size: 20px;
}
.events__board {
  font-size: 14px;
  padding: 0 12px;
  min-height: 44px;
}
.events__empty,
.events__note {
  text-align: center;
}
</style>
