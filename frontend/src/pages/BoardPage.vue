<script setup>
import { computed, onMounted, onUnmounted, ref } from 'vue'
import { useRoute } from 'vue-router'

import BottomNav from '../components/BottomNav.vue'
import KokArt from '../components/KokArt.vue'
import KokScene from '../components/KokScene.vue'
import PageHeader from '../components/PageHeader.vue'
import { startPolling } from '../participant/polling.js'
import { useBoardStore } from '../stores/board.js'

// 경품 현황판(C8, RESULT): 경품별 상태와 가린 당첨자, 지급과 수령 여부.
const route = useRoute()
const id = Number(route.params.eventId)
const boards = useBoardStore()
const board = computed(() => boards.boards[id] ?? null)
const error = ref('')

const STATUS = {
  SCHEDULED: '준비 중',
  OPEN: '진행 중',
  CLOSED: '마감',
  DRAWN: '추첨 완료',
  CANCELLED: '취소',
}

// 현황판은 실시간 이벤트를 받지 않으니, 열려 있는 동안 10초마다 다시 읽는다(추첨 완료 반영).
const REFRESH_MS = 10000
let disposed = false
let stopPolling = () => {}

async function load() {
  try {
    await boards.load(id)
    if (!disposed) {
      error.value = ''
    }
  } catch (failure) {
    if (!disposed) {
      error.value = failure.message
    }
  }
}

onMounted(() => {
  stopPolling = startPolling(load, REFRESH_MS)
})
onUnmounted(() => {
  disposed = true
  stopPolling()
})

const featured = computed(
  () =>
    board.value?.giveaways.find((g) => g.status === 'OPEN') ??
    board.value?.giveaways[0],
)
</script>
<template>
  <div class="qk-screen">
    <div class="qk-stage qk-stage--night">
      <PageHeader title="경품 현황" :back="`/events/${id}`" />
      <section v-if="featured">
        <span
          >{{ featured.type === 'FIRST_COME' ? '선착순' : '랜덤' }} ·
          {{ STATUS[featured.status] }}</span
        >
        <h1>{{ featured.prizeName }}</h1>
        <strong>{{ featured.winners.length }}명 당첨</strong>
      </section>
      <KokScene scene="board" :prize="featured?.prizeName" />
    </div>
    <main class="qk-sheet">
      <p v-if="error" class="qk-error" role="alert">{{ error }}</p>
      <p
        v-if="board && board.giveaways.length === 0"
        class="qk-muted board__empty"
      >
        아직 열린 경품이 없어요.
      </p>
      <article
        v-for="giveaway in board?.giveaways ?? []"
        :key="giveaway.giveawayId"
        class="qk-card board__card"
        :class="{ 'board__card--open': giveaway.status === 'OPEN' }"
      >
        <div class="board__top">
          <KokArt :prize="giveaway.prizeName" :size="52" />
          <span class="qk-chip">
            {{ giveaway.type === 'FIRST_COME' ? '선착순' : '랜덤' }}
          </span>
          <span
            class="board__state"
            :class="{ 'board__state--open': giveaway.status === 'OPEN' }"
          >
            {{ STATUS[giveaway.status] ?? giveaway.status }}
          </span>
        </div>
        <div class="board__name">
          <strong>{{ giveaway.prizeName }}</strong>
          <span>{{ giveaway.winners.length }}명 당첨</span>
        </div>
        <ul v-if="giveaway.winners.length" class="board__winners">
          <li v-for="(winner, index) in giveaway.winners" :key="index">
            <span>{{ winner.maskedNickname }}</span>
            <span
              :class="
                winner.claimStatus === 'CLAIMED'
                  ? 'qk-muted'
                  : 'board__delivered'
              "
            >
              {{ winner.claimStatus === 'CLAIMED' ? '수령함' : '지급됨' }}
            </span>
          </li>
        </ul>
      </article>
    </main>
    <BottomNav group="room" />
  </div>
</template>
<style scoped>
section {
  padding: 16px 24px 0;
  font-weight: 700;
  color: var(--qk-green);
}
h1 {
  color: white;
  margin: 6px 0;
}
section strong {
  font-size: 40px;
  letter-spacing: -0.05em;
  color: var(--qk-yellow);
}
.scene {
  aspect-ratio: 390/232;
  margin-top: -32px;
}
section {
  position: relative;
  z-index: 1;
}
main {
  flex: 1;
}
.board__card {
  padding: 8px 0 18px;
  border-radius: 0;
}
article + article,
li {
  border-top: 1px solid var(--qk-divider);
}
.board__top,
.board__name,
li {
  display: flex;
  align-items: center;
  gap: 8px;
}
.board__state {
  font-size: 15px;
  font-weight: 650;
}
.board__state--open,
.board__delivered {
  color: var(--qk-accent-text);
}
.board__name,
li {
  justify-content: space-between;
}
.board__name {
  font-size: 19px;
  margin-top: 6px;
}
.board__name span {
  flex: none;
  font-size: 15px;
}
ul {
  list-style: none;
  padding: 0;
  margin: 12px 0 0;
}
li {
  padding: 12px 0;
}
</style>
