<script setup>
import { onMounted, ref } from 'vue'
import { useRoute } from 'vue-router'

import { api } from '../api/http.js'
import PageHeader from '../components/PageHeader.vue'
import PushBanner from '../components/PushBanner.vue'
import { notificationsBack } from '../participant/backLinks.js'

// 알림 목록(C11, NOTI-03): 본인 알림을 최신순으로, 다음 쪽은 nextBefore로.
// 뒤로가기는 종 아이콘을 누른 화면(from)으로 돌아간다.
const route = useRoute()
const items = ref([])
const nextBefore = ref(null)
const loaded = ref(false)
const busy = ref(false)
const error = ref('')

const KINDS = {
  WON: { title: '경품에 당첨됐어요', icon: 'trophy' },
  COUPON_ASSIGNED: { title: '기프티콘이 도착했어요', icon: 'gift' },
  ANSWER_STARTED: { title: '내 질문에 답변을 시작했어요', icon: 'chat' },
}

onMounted(() => load())

async function load(before = null) {
  busy.value = true
  error.value = ''
  try {
    const query = before === null ? '' : `?before=${encodeURIComponent(before)}`
    const page = await api.get(`/api/me/notifications${query}`)
    items.value = before === null ? page.items : [...items.value, ...page.items]
    nextBefore.value = page.nextBefore ?? null
  } catch (failure) {
    error.value = failure.message
  } finally {
    busy.value = false
    loaded.value = true
  }
}

function kind(item) {
  return KINDS[item.type] ?? { title: '새 알림', icon: 'chat' }
}

function link(item) {
  return item.type === 'ANSWER_STARTED'
    ? `/events/${item.eventId}/questions`
    : '/me/wins'
}

function detail(item) {
  return item.type === 'ANSWER_STARTED'
    ? item.payload?.representativeText
    : item.payload?.prizeName
}

function timeText(value) {
  const minutes = Math.floor((Date.now() - new Date(value).getTime()) / 60000)
  if (minutes < 1) {
    return '방금'
  }
  if (minutes < 60) {
    return `${minutes}분 전`
  }
  return new Date(value).toLocaleDateString('ko-KR', {
    month: 'long',
    day: 'numeric',
  })
}
</script>

<template>
  <div>
    <PageHeader title="알림" :back="notificationsBack(route.query.from)" />
    <PushBanner />
    <main class="notices">
      <p v-if="error" class="qk-error notices__error" role="alert">
        {{ error }}
      </p>
      <p
        v-if="loaded && items.length === 0 && !error"
        class="qk-muted notices__empty"
      >
        아직 받은 알림이 없어요.
      </p>
      <RouterLink
        v-for="item in items"
        :key="item.id"
        :to="link(item)"
        class="notices__item"
      >
        <span
          class="notices__icon"
          :class="{ 'notices__icon--on': item.type !== 'ANSWER_STARTED' }"
          aria-hidden="true"
        >
          <svg
            width="20"
            height="20"
            viewBox="0 0 24 24"
            fill="none"
            stroke="currentColor"
            stroke-width="2"
            stroke-linecap="round"
            stroke-linejoin="round"
          >
            <template v-if="kind(item).icon === 'gift'">
              <rect x="3" y="8" width="18" height="4" rx="1" />
              <path d="M12 8v13M19 12v7a2 2 0 0 1-2 2H7a2 2 0 0 1-2-2v-7" />
            </template>
            <template v-else-if="kind(item).icon === 'trophy'">
              <path d="M8 21h8M12 17v4M7 4h10v5a5 5 0 0 1-10 0V4z" />
            </template>
            <path
              v-else
              d="M21 15a2 2 0 0 1-2 2H7l-4 4V5a2 2 0 0 1 2-2h14a2 2 0 0 1 2 2z"
            />
          </svg>
        </span>
        <span class="notices__body">
          <strong>{{ kind(item).title }}</strong>
          <span v-if="detail(item)" class="notices__detail">{{
            detail(item)
          }}</span>
          <span class="qk-muted notices__meta">
            <template v-if="item.payload?.eventTitle"
              >{{ item.payload.eventTitle }},
            </template>
            {{ timeText(item.createdAt) }}
          </span>
        </span>
      </RouterLink>
      <button
        v-if="nextBefore !== null"
        class="qk-btn qk-btn--secondary notices__more"
        :disabled="busy"
        @click="load(nextBefore)"
      >
        더 보기
      </button>
    </main>
  </div>
</template>

<style scoped>
.notices {
  display: flex;
  flex-direction: column;
  padding: 4px 0 16px;
}

.notices__error,
.notices__empty {
  padding: 16px;
}

.notices__empty {
  padding-top: 40px;
  text-align: center;
}

.notices__item {
  display: flex;
  gap: 12px;
  padding: 16px;
  border-bottom: 1px solid var(--qk-divider);
}

.notices__icon {
  width: 40px;
  height: 40px;
  flex-shrink: 0;
  display: flex;
  align-items: center;
  justify-content: center;
  border-radius: 50%;
  background: var(--qk-surface);
  color: var(--qk-text-sub);
}

.notices__icon--on {
  background: var(--qk-accent-tint);
  color: var(--qk-accent-text);
}

.notices__body {
  display: flex;
  flex-direction: column;
  gap: 3px;
  min-width: 0;
}

.notices__body strong {
  font-size: 15px;
  font-weight: 600;
}

.notices__detail {
  color: var(--qk-text-sub);
  font-size: 14px;
  overflow-wrap: anywhere;
}

.notices__meta {
  font-size: 12px;
}

.notices__more {
  margin: 16px;
}
</style>
