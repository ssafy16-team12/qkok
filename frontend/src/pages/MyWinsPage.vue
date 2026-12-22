<script setup>
import { storeToRefs } from 'pinia'
import { onMounted, ref } from 'vue'

import { ApiError } from '../api/http.js'
import PageHeader from '../components/PageHeader.vue'
import { useWinsStore } from '../stores/wins.js'

// 내 당첨(GIFT-08), 쿠폰 이미지 열기(GIFT-09), 수령 확인(GIFT-10).
const winsStore = useWinsStore()
const { all: wins } = storeToRefs(winsStore)
const error = ref('')
const coupon = ref(null)
const busy = ref(null)

const STATUS = {
  ASSIGNED: '지급 완료',
  CLAIMED: '수령 완료',
  COUPON_PENDING: '지급 대기',
}

onMounted(load)

async function load() {
  try {
    await winsStore.load()
  } catch (failure) {
    error.value = failure.message
  }
}

async function openCoupon(win) {
  busy.value = win.winnerId
  error.value = ''
  try {
    const opened = await winsStore.openCoupon(win.winnerId)
    coupon.value = { ...opened, win }
  } catch (failure) {
    error.value =
      failure instanceof ApiError && failure.status === 409
        ? '쿠폰 이미지를 열 수 없어요. 보관 기간이 지났을 수 있어요.'
        : failure.message
  } finally {
    busy.value = null
  }
}

async function claim(win) {
  busy.value = win.winnerId
  error.value = ''
  try {
    await winsStore.claim(win.winnerId)
  } catch (failure) {
    error.value = failure.message
  } finally {
    busy.value = null
  }
}

function dateText(value) {
  return value
    ? new Date(value).toLocaleDateString('ko-KR', {
        year: 'numeric',
        month: 'long',
        day: 'numeric',
      })
    : null
}
</script>

<template>
  <div class="wins">
    <PageHeader title="내 당첨" back="/" />
    <main class="wins__main">
      <p v-if="error" class="qk-error" role="alert">{{ error }}</p>
      <p v-if="wins && wins.length === 0" class="qk-muted wins__empty">
        아직 당첨된 경품이 없어요.
      </p>
      <article
        v-for="win in wins ?? []"
        :key="win.winnerId"
        class="qk-card wins__card"
        :class="{ 'wins__card--new': win.status === 'ASSIGNED' }"
      >
        <div class="wins__top">
          <span
            class="wins__status"
            :class="{ 'wins__status--on': win.status === 'ASSIGNED' }"
          >
            {{ STATUS[win.status] ?? win.status }}
          </span>
        </div>
        <strong class="wins__prize">{{ win.prizeName }}</strong>
        <span class="qk-muted wins__meta">
          {{ win.eventTitle }}, {{ win.winRank }}번째 당첨
        </span>
        <span v-if="win.couponExpiresAt" class="qk-muted wins__meta">
          {{ dateText(win.couponExpiresAt) }}까지 사용
        </span>
        <div v-if="win.status !== 'COUPON_PENDING'" class="wins__actions">
          <button
            class="qk-btn"
            :class="{ 'qk-btn--secondary': win.status === 'CLAIMED' }"
            :disabled="busy === win.winnerId"
            @click="openCoupon(win)"
          >
            {{ win.status === 'CLAIMED' ? '다시 열기' : '쿠폰 열기' }}
          </button>
          <button
            v-if="win.status === 'ASSIGNED'"
            class="qk-btn qk-btn--secondary"
            :disabled="busy === win.winnerId"
            @click="claim(win)"
          >
            수령 확인
          </button>
        </div>
      </article>
      <p v-if="wins?.length" class="qk-muted wins__note">
        쿠폰 이미지는 본인만 열 수 있고 열 때마다 잠깐 동안만 보여요
      </p>
    </main>

    <div
      v-if="coupon"
      class="coupon"
      role="dialog"
      aria-modal="true"
      aria-label="쿠폰"
    >
      <div class="coupon__card">
        <span class="qk-chip">당첨 쿠폰</span>
        <h2>{{ coupon.win.prizeName }}</h2>
        <img
          :src="coupon.imageUrl"
          :alt="`${coupon.win.prizeName} 쿠폰 이미지`"
        />
        <span v-if="coupon.expiresAt" class="coupon__expiry">
          {{ dateText(coupon.expiresAt) }}까지 사용
        </span>
      </div>
      <button
        class="qk-btn qk-btn--secondary qk-btn--block"
        @click="coupon = null"
      >
        닫기
      </button>
    </div>
  </div>
</template>

<style scoped>
.wins__main {
  display: flex;
  flex-direction: column;
  gap: 12px;
  padding: 16px;
}

.wins__empty {
  padding: 40px 0;
  text-align: center;
}

.wins__card {
  display: flex;
  flex-direction: column;
  gap: 6px;
  padding: 16px;
}

.wins__card--new {
  border: 1px solid var(--qk-accent-tint);
}

.wins__status {
  padding: 1px 10px;
  border: 1px solid var(--qk-line);
  border-radius: 24px;
  color: var(--qk-text-muted);
  font-size: 12px;
}

.wins__status--on {
  border-color: var(--qk-accent-text);
  background: var(--qk-accent);
  color: var(--qk-on-accent);
  font-weight: 600;
}

.wins__prize {
  margin-top: 6px;
  font-size: 18px;
}

.wins__meta {
  font-size: 13px;
}

.wins__actions {
  display: flex;
  gap: 8px;
  margin-top: 8px;
}

.wins__actions .qk-btn {
  flex-grow: 1;
  height: 46px;
  font-size: 15px;
}

.wins__note {
  font-size: 13px;
  text-align: center;
  line-height: 1.5;
}

.coupon {
  position: fixed;
  inset: 0;
  z-index: 10;
  max-width: 480px;
  margin: 0 auto;
  padding: 56px 20px 24px;
  display: flex;
  flex-direction: column;
  justify-content: space-between;
  gap: 16px;
  background: var(--qk-bg);
}

/* 쿠폰 카드는 쿠폰 이미지가 잘 보이도록 두 모드 모두 밝은 카드로 둔다. */
.coupon__card {
  display: flex;
  flex-direction: column;
  align-items: center;
  gap: 14px;
  padding: 20px;
  border-radius: var(--qk-radius);
  background: #effdf2;
  color: #323232;
  text-align: center;
}

.coupon__card .qk-chip {
  border-color: #1f8f3c;
  color: #1f8f3c;
}

.coupon__card h2 {
  margin: 0;
  font-size: 20px;
}

.coupon__card img {
  width: 100%;
  max-height: 55dvh;
  object-fit: contain;
  border-radius: var(--qk-radius);
}

.coupon__expiry {
  color: #666666;
  font-size: 13px;
}
</style>
