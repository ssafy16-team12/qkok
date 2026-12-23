<script setup>
import { computed, ref } from 'vue'
import { useRouter } from 'vue-router'

import ActionSheet from '../../components/ActionSheet.vue'
import BottomNav from '../../components/BottomNav.vue'
import KokArt from '../../components/KokArt.vue'
import KokScene from '../../components/KokScene.vue'
import HostHeader from '../../components/host/HostHeader.vue'
import { errorMessage, useHostEvent } from '../../host/event.js'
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
const joinCode = hostEvents.joinCode(props.eventId)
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

const confirming = ref(false)
async function end() {
  confirming.value = false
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
  <div class="qk-screen">
    <HostHeader :back="{ name: 'home' }" title="행사 관리" />
    <main v-if="problem" class="qk-stack">
      <p class="qk-error" role="alert">{{ problem }}</p>
    </main>
    <template v-else-if="event">
      <main :class="live ? 'qk-stack' : 'qk-screen'">
        <section class="qk-stage qk-stage--green" :class="{ compact: live }">
          <div class="heading">
            <span v-if="live" class="qk-live">LIVE</span>
            <strong v-else>{{ ended ? '행사 종료' : '시작 전' }}</strong>
            <h1>{{ event.title }}</h1>
          </div>
          <KokArt v-if="live" name="host" size="38%" motion="float" />
          <div v-if="!ended" class="code">
            <span>참여 코드</span>
            <strong v-if="joinCode">{{ joinCode }}</strong>
            <p v-else>행사를 만든 기기에서 볼 수 있어요</p>
            <button
              v-if="joinCode"
              class="qk-btn qk-btn--ink"
              @click="copyCode"
            >
              {{ copied ? '복사됨' : '코드 복사' }}
            </button>
          </div>
          <KokScene v-if="!live" :scene="ended ? 'hostEnd' : 'ready'" />
        </section>
        <p v-if="error" class="qk-error" role="alert">{{ error }}</p>
        <template v-if="live">
          <div class="qk-card">
            <RouterLink
              :to="{ name: 'host-questions', params: { eventId } }"
              class="qk-row"
              ><KokArt name="kok" />
              <div>
                질문 목록<small>{{ questionSummary }}</small>
              </div></RouterLink
            >
            <RouterLink
              :to="{ name: 'host-giveaways', params: { eventId } }"
              class="qk-row"
              ><KokArt />
              <div>
                선착순·추첨<small>{{ giveawaySummary(giveaways) }}</small>
              </div></RouterLink
            >
            <RouterLink
              :to="{ name: 'host-coupon-list', params: { eventId } }"
              class="qk-row"
              ><KokArt name="ticket" />
              <div>
                쿠폰 관리<small
                  >배정 가능 {{ availableCouponTotal(giveaways) }}장</small
                >
              </div></RouterLink
            >
          </div>
          <RouterLink
            v-if="chatRoute"
            :to="chatRoute"
            class="qk-btn qk-btn--ink"
            >채팅방 들어가기</RouterLink
          >
          <button
            class="host-btn-danger"
            :disabled="busy"
            @click="confirming = true"
          >
            행사 종료
          </button>
          <ActionSheet
            v-if="confirming"
            aria-labelledby="end-title"
            @dismiss="confirming = false"
          >
            <KokArt name="goodbye" motion="nod" :size="100" />
            <h2 id="end-title">행사를 종료할까요?</h2>
            <p class="qk-muted">
              채팅이 닫히고 진행 중인 선착순·추첨과 답변도 함께 끝나요.
            </p>
            <div class="actions">
              <button
                class="qk-btn qk-btn--secondary"
                autofocus
                @click="confirming = false"
              >
                취소
              </button>
              <button class="host-btn-danger" @click="end">종료하기</button>
            </div></ActionSheet
          >
        </template>
        <section v-else-if="ended" class="qk-sheet">
          <h2>행사가 끝났어요</h2>
          <p class="qk-muted">확정된 당첨과 쿠폰은 그대로 남아요.</p>
          <RouterLink
            class="qk-row"
            :to="{ name: 'board', params: { eventId } }"
            ><KokArt />경품 결과</RouterLink
          >
          <RouterLink
            class="qk-row"
            :to="{ name: 'host-questions', params: { eventId } }"
            ><KokArt name="mic" />질문 기록</RouterLink
          >
          <RouterLink class="qk-btn qk-btn--ink qk-btn--block" to="/"
            >홈으로</RouterLink
          >
        </section>
        <section v-else class="qk-sheet">
          <h2>참여 코드를 공유해 주세요</h2>
          <p class="qk-muted">
            지금은 입장만 할 수 있어요. 행사를 시작하면 채팅이 열리고
            선착순·추첨을 만들 수 있어요.
          </p>
          <button
            class="qk-btn qk-btn--ink qk-btn--block"
            :disabled="busy"
            @click="start"
          >
            {{ busy ? '시작하는 중…' : '행사 시작하기' }}
          </button>
        </section>
      </main>
      <BottomNav v-if="live" group="host" />
    </template>
  </div>
</template>
<style scoped>
.qk-stage {
  display: flex;
  flex-direction: column;
  flex: 1;
  gap: 16px;
  padding-top: 24px;
  container-type: inline-size;
}
.heading {
  margin: 0 20px;
}
h1 {
  margin-top: 8px;
}
.code {
  display: flex;
  flex-direction: column;
  align-items: center;
  gap: 8px;
  background: white;
  margin: 0 20px;
  padding: 20px;
  border-radius: 24px;
  font-weight: 700;
}
.code strong {
  font-size: 11cqw;
  letter-spacing: 0.03em;
  font-weight: 850;
}
.code button {
  min-height: 42px;
}
.scene {
  aspect-ratio: 390/254;
  margin-top: auto;
}
.compact {
  flex: none;
  border-radius: 24px;
  padding-bottom: 22px;
}
.compact .kok {
  position: absolute;
  bottom: 0;
  right: -2%;
}
.compact .code {
  align-items: flex-start;
  padding: 0;
  background: none;
  width: 60%;
}
.compact .code strong {
  font-size: 9cqw;
  letter-spacing: -0.04em;
}
.qk-muted {
  margin: 10px 0 16px;
  font-size: 16px;
}
.qk-card {
  padding: 8px 18px;
}
.actions {
  display: flex;
  gap: 8px;
}
.actions button {
  flex: 1;
}
.qk-error {
  margin: 24px;
}
</style>
