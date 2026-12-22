<script setup>
import { storeToRefs } from 'pinia'
import { onMounted, ref } from 'vue'
import { useRoute } from 'vue-router'

import KokArt from '../components/KokArt.vue'
import PageHeader from '../components/PageHeader.vue'
import PushBanner from '../components/PushBanner.vue'
import { notificationsBack } from '../participant/backLinks.js'
import { useNotificationsStore } from '../stores/notifications.js'

// 알림 목록(C11, NOTI-03): 본인 알림을 최신순으로, 다음 쪽은 nextBefore로.
// 뒤로가기는 종 아이콘을 누른 화면(from)으로 돌아간다.
const route = useRoute()
const notifications = useNotificationsStore()
const { items, nextBefore } = storeToRefs(notifications)
const loaded = ref(false)
const busy = ref(false)
const error = ref('')

const KINDS = {
  WON: { title: '경품에 당첨됐어요', icon: 'win' },
  COUPON_ASSIGNED: { title: '기프티콘이 도착했어요', icon: 'gift' },
  ANSWER_STARTED: { title: '내 질문에 답변을 시작했어요', icon: 'kok' },
}

onMounted(() => load())

async function load(before = null) {
  busy.value = true
  error.value = ''
  try {
    await notifications.load(before)
  } catch (failure) {
    error.value = failure.message
  } finally {
    busy.value = false
    loaded.value = true
  }
}

function kind(item) {
  return KINDS[item.type] ?? { title: '새 알림', icon: 'kok' }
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

function day(value) {
  const date = new Date(value)
  return date.toDateString() === new Date().toDateString()
    ? '오늘'
    : date.toLocaleDateString('ko-KR')
}
</script>
<template>
  <div>
    <PageHeader title="알림" :back="notificationsBack(route.query.from)" />
    <main class="notices qk-stack">
      <PushBanner />
      <p v-if="error" class="qk-error notices__error" role="alert">
        {{ error }}
      </p>
      <p
        v-if="loaded && items.length === 0 && !error"
        class="qk-muted notices__empty"
      >
        <KokArt name="bell" :size="124" /><br />아직 받은 알림이 없어요.
      </p>
      <template v-for="(item, index) in items" :key="item.id">
        <h2
          v-if="
            !index || day(items[index - 1].createdAt) !== day(item.createdAt)
          "
          class="qk-subtitle"
        >
          {{ day(item.createdAt) }}
        </h2>
        <RouterLink :to="link(item)" class="qk-card qk-row">
          <KokArt
            :name="kind(item).icon"
            :prize="item.type === 'COUPON_ASSIGNED' ? detail(item) : ''"
            :size="62"
          />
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
        </RouterLink></template
      >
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
h2 {
  margin-top: 10px;
}
.qk-row {
  padding: 14px;
  border: none;
}
.notices__body {
  display: grid;
  gap: 5px;
}
.notices__detail {
  font-size: 15px;
  font-weight: 500;
}
.notices__empty {
  text-align: center;
  margin-top: 48px;
}
</style>
