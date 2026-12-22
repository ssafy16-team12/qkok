<script setup>
import { storeToRefs } from 'pinia'
import { onMounted, ref } from 'vue'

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
</script>

<template>
  <div class="events">
    <PageHeader title="참여한 행사" back="/" />
    <main class="events__main">
      <p v-if="error" class="qk-error" role="alert">{{ error }}</p>
      <p v-if="events && events.length === 0" class="qk-muted events__empty">
        아직 참여한 행사가 없어요.
      </p>
      <article
        v-for="event in events ?? []"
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
  </div>
</template>

<style scoped>
.events__main {
  display: flex;
  flex-direction: column;
  gap: 12px;
  padding: 16px;
}

.events__empty {
  padding: 40px 0;
  text-align: center;
}

.events__card {
  display: flex;
  flex-direction: column;
  gap: 12px;
  padding: 16px;
}

.events__open {
  display: flex;
  flex-direction: column;
  gap: 6px;
}

.events__tags {
  display: flex;
  gap: 6px;
}

.events__status,
.events__host {
  padding: 1px 10px;
  border: 1px solid var(--qk-line);
  border-radius: 24px;
  color: var(--qk-text-muted);
  font-size: 12px;
}

.events__status--live {
  border-color: var(--qk-accent-text);
  background: var(--qk-accent);
  color: var(--qk-on-accent);
  font-weight: 600;
}

.events__host {
  color: var(--qk-accent-text, var(--qk-accent));
}

.events__title {
  margin-top: 4px;
  font-size: 18px;
}

.events__meta {
  font-size: 13px;
}

.events__board {
  height: 44px;
  display: flex;
  align-items: center;
  justify-content: center;
  font-size: 15px;
}

.events__note {
  font-size: 13px;
  text-align: center;
}
</style>
