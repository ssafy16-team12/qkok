<script setup>
import { computed, ref } from 'vue'
import { useRouter } from 'vue-router'

import HostHeader from '../../components/host/HostHeader.vue'
import { errorMessage, useHostEvent } from '../../host/event.js'
import { recallJoinCode } from '../../host/joinCodes.js'
import { useLiveRefresh } from '../../host/live.js'
import { availableCouponTotal, giveawaySummary } from '../../host/model.js'
import { useHostEventStore } from '../../stores/hostEvent.js'
import { useHostGiveawaysStore } from '../../stores/hostGiveaways.js'
import { useHostQuestionsStore } from '../../stores/hostQuestions.js'

// C16 대시보드 시작 전, C17 대시보드 진행 중(ROOM-03·04)
const props = defineProps({ eventId: { type: String, required: true } })

const router = useRouter()
const {
  event,
  problem,
  load: loadEvent,
  live,
  ended,
} = useHostEvent(props.eventId)
const hostEvents = useHostEventStore()
const hostGiveaways = useHostGiveawaysStore()
const hostQuestions = useHostQuestionsStore()
const joinCode = recallJoinCode(props.eventId)
const giveaways = computed(() => hostGiveaways.list(props.eventId))
const questionGroups = computed(() => hostQuestions.activeOf(props.eventId))
const error = ref('')
const busy = ref(false)
const copied = ref(false)

const chatRoute = computed(() =>
  router.hasRoute('room')
    ? { name: 'room', params: { eventId: props.eventId } }
    : null,
)
const questionSummary = computed(() => {
  const open = questionGroups.value.filter(
    (group) => group.status === 'OPEN',
  ).length
  const answering = questionGroups.value.filter(
    (group) => group.status === 'ANSWERING',
  ).length
  if (open + answering === 0) {
    return '아직 들어온 질문이 없어요'
  }
  return `답변 대기 ${open}묶음, 답변 중 ${answering}묶음`
})

async function load() {
  await loadEvent()
  if (!live.value) {
    return
  }
  try {
    await Promise.all([
      hostGiveaways.load(props.eventId),
      hostQuestions.loadActive(props.eventId),
    ])
  } catch (failure) {
    error.value = errorMessage(failure)
  }
}

const { refresh } = useLiveRefresh(load, { roomId: props.eventId })

async function copyCode() {
  try {
    await navigator.clipboard.writeText(joinCode)
    copied.value = true
    setTimeout(() => (copied.value = false), 1500)
  } catch {
    error.value = '복사하지 못했어요. 코드를 직접 알려 주세요.'
  }
}

async function start() {
  await run(() => hostEvents.start(props.eventId))
}

async function end() {
  if (
    !window.confirm(
      '행사를 종료할까요? 채팅이 닫히고 진행 중인 경품과 답변도 함께 끝나요.',
    )
  ) {
    return
  }
  await run(() => hostEvents.end(props.eventId))
}

async function run(action) {
  if (busy.value) {
    return
  }
  busy.value = true
  error.value = ''
  try {
    await action()
    await refresh()
  } catch (failure) {
    error.value = errorMessage(failure)
  } finally {
    busy.value = false
  }
}
</script>

<template>
  <div class="host-page">
    <HostHeader :back="{ name: 'home' }">
      <template #title>
        <div v-if="event" class="dash__title">
          <span v-if="live" class="host-badge host-badge--live">LIVE</span>
          <span v-else-if="ended" class="host-badge">종료</span>
          <span v-else class="host-badge">준비 중</span>
          <span class="dash__name">{{ event.title }}</span>
        </div>
      </template>
    </HostHeader>

    <main v-if="problem" class="host-main">
      <p class="qk-error" role="alert">{{ problem }}</p>
    </main>

    <main v-else-if="event" class="host-main">
      <section
        class="qk-card dash__code"
        :class="{ 'dash__code--compact': live }"
      >
        <div class="dash__code-text">
          <span class="dash__label">참여 코드</span>
          <span v-if="joinCode" class="dash__code-value">{{ joinCode }}</span>
          <span v-else class="qk-muted dash__code-missing">
            행사를 만든 기기에서 볼 수 있어요
          </span>
        </div>
        <div v-if="joinCode" class="dash__code-actions">
          <button class="qk-btn qk-btn--secondary dash__copy" @click="copyCode">
            {{ copied ? '복사됨' : live ? '복사' : '코드 복사' }}
          </button>
          <button v-if="!live && !ended" class="host-btn-ghost" disabled>
            QR, 링크 곧 제공
          </button>
        </div>
      </section>

      <template v-if="live">
        <RouterLink v-if="chatRoute" :to="chatRoute" class="dash__chat">
          <svg
            width="22"
            height="22"
            viewBox="0 0 24 24"
            fill="none"
            stroke="currentColor"
            stroke-width="2"
            stroke-linecap="round"
            stroke-linejoin="round"
            aria-hidden="true"
          >
            <path
              d="M21 15a2 2 0 0 1-2 2H7l-4 4V5a2 2 0 0 1 2-2h14a2 2 0 0 1 2 2z"
            />
          </svg>
          <span class="dash__link-body">
            <strong>채팅방 들어가기</strong>
            <span>공지와 답변을 채팅으로 보내요</span>
          </span>
        </RouterLink>
        <RouterLink
          :to="{ name: 'host-questions', params: { eventId } }"
          class="host-link-card host-link-card--tint"
        >
          <span class="dash__link-body">
            <strong>질문 목록</strong>
            <span class="host-accent">{{ questionSummary }}</span>
          </span>
          <span class="host-chevron" aria-hidden="true" />
        </RouterLink>
        <RouterLink
          :to="{ name: 'host-giveaways', params: { eventId } }"
          class="host-link-card"
        >
          <span class="dash__link-body">
            <strong>경품 운영</strong>
            <span>{{ giveawaySummary(giveaways) }}</span>
          </span>
          <span class="host-chevron" aria-hidden="true" />
        </RouterLink>
        <RouterLink
          :to="{ name: 'host-giveaways', params: { eventId } }"
          class="host-link-card"
        >
          <span class="dash__link-body">
            <strong>쿠폰 관리</strong>
            <span>배정 가능 {{ availableCouponTotal(giveaways) }}장</span>
          </span>
          <span class="host-chevron" aria-hidden="true" />
        </RouterLink>
      </template>

      <section v-else-if="!ended" class="host-note">
        <strong>시작한 뒤에 준비해요</strong>
        <span
          >경품 만들기와 쿠폰 등록은 행사를 시작하면 열려요. 시작하기 전에는
          참여자가 입장만 할 수 있고 채팅은 보낼 수 없어요.</span
        >
      </section>

      <section v-else class="host-note">
        <strong>종료된 행사예요</strong>
        <span
          >채팅과 경품, 답변이 모두 끝났어요. 확정된 당첨과 쿠폰은 그대로
          남아요.</span
        >
      </section>

      <p v-if="error" class="qk-error" role="alert">{{ error }}</p>
      <div class="host-spacer" />

      <template v-if="live">
        <button class="host-btn-danger" :disabled="busy" @click="end">
          행사 종료
        </button>
        <p class="dash__hint">
          종료하면 채팅이 닫히고 진행 중인 경품과 답변도 함께 끝나요
        </p>
      </template>
      <button
        v-else-if="!ended"
        class="qk-btn qk-btn--block dash__start"
        :disabled="busy"
        @click="start"
      >
        {{ busy ? '시작하는 중…' : '행사 시작하기' }}
      </button>
    </main>
  </div>
</template>

<style scoped>
.dash__title {
  display: flex;
  align-items: center;
  gap: 6px;
  min-width: 0;
}

.dash__name {
  font-size: 16px;
  font-weight: 600;
  white-space: nowrap;
  overflow: hidden;
  text-overflow: ellipsis;
}

.dash__code {
  padding: 18px 16px;
  display: flex;
  flex-direction: column;
  gap: 10px;
}

.dash__code--compact {
  padding: 16px;
  flex-direction: row;
  align-items: center;
  justify-content: space-between;
}

.dash__code-text {
  display: flex;
  flex-direction: column;
  gap: 4px;
}

.dash__label {
  font-size: 13px;
  color: var(--qk-text-sub);
}

.dash__code-value {
  font-size: 32px;
  font-weight: 700;
  letter-spacing: 4px;
  font-variant-numeric: tabular-nums;
}

.dash__code--compact .dash__code-value {
  font-size: 24px;
  letter-spacing: 3px;
}

.dash__code-missing {
  font-size: 14px;
}

.dash__code-actions {
  display: flex;
  gap: 8px;
}

.dash__code:not(.dash__code--compact) .dash__code-actions > * {
  flex-grow: 1;
}

.dash__copy {
  height: 42px;
  font-size: 14px;
}

.dash__code--compact .dash__copy {
  height: 40px;
  padding: 0 14px;
}

.dash__chat {
  background: var(--qk-accent);
  color: var(--qk-on-accent);
  border-radius: var(--qk-radius);
  padding: 16px;
  display: flex;
  align-items: center;
  gap: 12px;
}

.dash__chat .dash__link-body strong {
  font-weight: 700;
}

.dash__chat .dash__link-body span {
  font-weight: 500;
  color: inherit;
}

.dash__link-body {
  flex-grow: 1;
  display: flex;
  flex-direction: column;
  gap: 3px;
}

.dash__link-body strong {
  font-size: 16px;
  font-weight: 600;
}

.dash__link-body span {
  font-size: 13px;
  color: var(--qk-text-sub);
}

.dash__link-body span.host-accent {
  color: var(--qk-accent-text, var(--qk-accent));
}

.dash__start {
  height: 54px;
  font-size: 17px;
  font-weight: 700;
}

.dash__hint {
  margin: 0;
  font-size: 13px;
  color: var(--qk-text-muted);
  text-align: center;
  line-height: 1.45;
}
</style>
