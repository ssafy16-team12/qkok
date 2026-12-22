<script setup>
import { computed, onMounted, onUnmounted, ref } from 'vue'
import { useRoute } from 'vue-router'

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
</script>

<template>
  <div>
    <PageHeader title="경품 현황" :back="`/events/${id}`" />
    <main class="board">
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
  </div>
</template>

<style scoped>
.board {
  display: flex;
  flex-direction: column;
  gap: 12px;
  padding: 16px;
}

.board__empty {
  padding: 40px 0;
  text-align: center;
}

.board__card {
  display: flex;
  flex-direction: column;
  gap: 12px;
  padding: 16px;
}

.board__card--open {
  border: 1px solid var(--qk-accent-tint);
}

.board__top,
.board__name {
  display: flex;
  align-items: center;
  justify-content: space-between;
}

.board__state {
  color: var(--qk-text-sub);
  font-size: 13px;
  font-weight: 600;
}

.board__state--open {
  color: var(--qk-accent-text);
}

.board__name strong {
  font-size: 18px;
}

.board__name span {
  font-size: 14px;
  font-weight: 700;
}

.board__winners {
  margin: 0;
  padding: 12px 0 0;
  border-top: 1px solid var(--qk-line);
  list-style: none;
  display: flex;
  flex-direction: column;
  gap: 8px;
  font-size: 14px;
}

.board__winners li {
  display: flex;
  justify-content: space-between;
}

.board__delivered {
  color: var(--qk-accent-text);
}
</style>
