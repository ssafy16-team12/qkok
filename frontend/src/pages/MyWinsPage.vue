<script setup>
import { storeToRefs } from 'pinia'
import { computed, inject, onMounted, onUnmounted, ref } from 'vue'
import { useRoute } from 'vue-router'

import { ApiError } from '../api/http.js'
import ActionSheet from '../components/ActionSheet.vue'
import BottomNav from '../components/BottomNav.vue'
import KokArt from '../components/KokArt.vue'
import KokScene from '../components/KokScene.vue'
import PageHeader from '../components/PageHeader.vue'
import { roomVisitKey } from '../participant/backLinks.js'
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

const route = useRoute()
const visit = inject(roomVisitKey, null)
const highlight = computed(() =>
  wins.value?.find((win) => win.status === 'ASSIGNED'),
)
let disposed = false
onMounted(load)
onUnmounted(() => {
  disposed = true
})

async function load() {
  try {
    const list = await winsStore.load()
    if (disposed) return
    const target = list?.find(
      (win) => String(win.winnerId) === route.query.winnerId,
    )
    if (
      target &&
      ['ASSIGNED', 'CLAIMED'].includes(target.status) &&
      !busy.value &&
      !coupon.value
    )
      await openCoupon(target)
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

const ordered = computed(() =>
  highlight.value
    ? [highlight.value, ...wins.value.filter((win) => win !== highlight.value)]
    : (wins.value ?? []),
)
</script>
<template>
  <div class="qk-screen">
    <PageHeader
      title="당첨함"
      :back="visit ? `/events/${visit.eventId}` : '/'"
    />
    <main class="qk-stack">
      <p v-if="error" class="qk-error" role="alert">{{ error }}</p>
      <section v-if="wins?.length === 0" class="qk-stage empty">
        <h1 class="qk-stage__title">아직 받은<br />경품이 없어요</h1>
        <KokScene scene="empty" />
        <RouterLink to="/" class="qk-btn qk-btn--ink qk-btn--block"
          >행사 참여하기</RouterLink
        >
      </section>
      <article
        v-for="win in ordered"
        :key="win.winnerId"
        class="qk-card wins__card"
        :class="{ 'qk-stage qk-stage--green': win === highlight }"
      >
        <KokArt v-if="win !== highlight" :prize="win.prizeName" :size="68" />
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
        <KokScene
          v-if="win === highlight"
          :prize="win.prizeName"
          scene="ticket"
        />
        <div v-if="win.status !== 'COUPON_PENDING'" class="wins__actions">
          <button
            class="qk-btn"
            :class="
              win.status === 'CLAIMED' ? 'qk-btn--secondary' : 'qk-btn--ink'
            "
            :disabled="busy !== null"
            @click="openCoupon(win)"
          >
            {{ win.status === 'CLAIMED' ? '다시 열기' : '쿠폰 열기' }}
          </button>
          <button
            v-if="win.status === 'ASSIGNED'"
            class="qk-btn qk-btn--secondary"
            :disabled="busy !== null"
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

    <BottomNav /><ActionSheet
      v-if="coupon"
      class="coupon"
      aria-label="쿠폰"
      @dismiss="coupon = null"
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
      <button class="qk-btn qk-btn--ink qk-btn--block" @click="coupon = null">
        닫기
      </button>
    </ActionSheet>
  </div>
</template>
<style scoped>
.wins__status {
  font-weight: 650;
  font-size: 14px;
}
.wins__status--on {
  background: var(--qk-yellow);
  color: var(--qk-ink);
  padding: 5px 10px;
  display: inline-flex;
  border-radius: 10px;
}
.wins__prize {
  display: block;
  font-size: 21px;
  letter-spacing: -0.04em;
  margin: 8px 0;
}
.wins__meta {
  display: block;
}
.wins__actions {
  display: flex;
  gap: 8px;
  margin-top: 14px;
}
.wins__actions button {
  flex: 1;
  padding: 0 8px;
}
.wins__card .kok {
  float: right;
}
.qk-stage--green .wins__prize {
  font-size: 32px;
  line-height: 1.1;
}
.qk-stage--green .qk-muted {
  color: var(--qk-forest);
}
.scene {
  aspect-ratio: 390/238;
}
.qk-stage--green .wins__actions {
  border-top: 2px dashed #1c803e;
  padding-top: 16px;
}
.empty {
  padding: 24px 16px;
  border-radius: 24px;
}
.empty h1 {
  padding-left: 6px;
}
.empty .scene {
  aspect-ratio: 390/444;
}
.coupon__card {
  display: grid;
  gap: 14px;
  text-align: center;
  justify-items: center;
  margin-bottom: 16px;
}
.coupon__card img {
  max-height: 55dvh;
  width: 100%;
  object-fit: contain;
  border-radius: 16px;
  background: white;
}
</style>
