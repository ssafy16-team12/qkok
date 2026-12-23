<script setup>
import {
  computed,
  onActivated,
  onDeactivated,
  onMounted,
  onUnmounted,
  reactive,
  ref,
  watch,
} from 'vue'
import { useRoute, useRouter } from 'vue-router'

import { createChatConnection } from '../chat/connection.js'
import BellLink from '../components/BellLink.vue'
import BottomNav from '../components/BottomNav.vue'
import ChatPanel from '../components/ChatPanel.vue'
import KokArt from '../components/KokArt.vue'
import KokScene from '../components/KokScene.vue'
import PageHeader from '../components/PageHeader.vue'
import WinCelebration from '../components/WinCelebration.vue'
import { roomBack } from '../participant/backLinks.js'
import {
  accepted,
  chatBatch,
  createChatState,
  forget,
  joinRetryDelay,
  markUnconfirmed,
  rejected,
  resetBoundary,
  retryId,
  roomJoined,
  sending,
  timeline,
} from '../participant/chatState.js'
import {
  bannerGiveaways,
  decidesWinners,
  refreshesGiveaways,
} from '../participant/giveaways.js'
import { loadFailure } from '../participant/roomLoad.js'
import { useNotificationsStore } from '../stores/notifications.js'
import { useRoomStore } from '../stores/room.js'
import { useSessionStore } from '../stores/session.js'
import { useWinsStore } from '../stores/wins.js'

// 행사방(C5, C6, C13, C14). 행사 상태 복원(ROOM-06), 채팅(CHAT-01, 02, 12), 경품 배너(PRIZE-04, 05).
// AppRoot는 같은 행사의 탭과 알림·당첨함을 오갈 때 이 화면과 구독을 유지한다.
// 행사와 활성 경품은 room store, 채팅 타임라인은 이 화면의 연결과 수명이 같아 화면에 둔다.
const route = useRoute()
const router = useRouter()
const session = useSessionStore()
const rooms = useRoomStore()
const notifications = useNotificationsStore()
const winsStore = useWinsStore()
const id = Number(route.params.eventId)
const POLL_MS = 5000
const REFRESH_SPREAD_MS = 3000

// 들어올 때마다 서버 상태부터 다시 읽는다(ROOM-06).
rooms.reset(id)
const event = computed(() => rooms.room(id)?.event ?? null)
const giveaways = computed(() => rooms.room(id)?.giveaways ?? [])
const loadError = ref('')
// 이미 보이는 채팅방을 다시 읽다 실패하면 화면은 두고 안내와 다시 불러오기만 보인다.
const refreshError = ref('')
const chat = reactive(createChatState(session.user?.id))
const items = computed(() => timeline(chat))
const connected = ref(false)
// 방 구독 승인(ROOM_JOINED)을 받은 뒤에만 보낼 수 있다(SPEC 8.3).
const joined = ref(false)
const connectionError = ref('')
const cooldown = ref(0)
const winNotice = ref(null)
const canSend = computed(
  () => connected.value && joined.value && cooldown.value === 0,
)

let disposed = false
let connection = null
let stopRoom = null
let pollTimer = null
let cooldownTimer = null
let joinRetryTimer = null
let joinFailures = 0
const active = ref(true)
const celebrations = ref([])
const knownWins = new Set()
let initialized = false
onActivated(() => {
  active.value = true
})
onDeactivated(() => {
  active.value = false
})

// 답변 시작은 채팅 이벤트가 아니다. 알림에서 확인된 이 행사의 최근 소식만 안내한다.
const answerNotice = ref(false)
const enteredAt = Date.now()
watch(
  () => notifications.items,
  (items) => {
    answerNotice.value = items.some(
      (item) =>
        item.type === 'ANSWER_STARTED' &&
        item.eventId === id &&
        Date.parse(item.createdAt) >= enteredAt,
    )
  },
)

const banner = computed(() => bannerGiveaways(giveaways.value))

// 종료를 알게 되면(EVENT_ENDED 또는 전송 거절 뒤 다시 읽기) 채팅 연결을 닫는다.
watch(
  () => event.value?.status,
  (status) => {
    if (status === 'ENDED') {
      connection?.disconnect()
    }
  },
)

async function loadEvent() {
  try {
    await rooms.load(id)
    if (disposed) {
      return
    }
    loadError.value = ''
    refreshError.value = ''
  } catch (failure) {
    if (disposed) {
      return
    }
    const { block, notice } = loadFailure(failure, event.value !== null)
    loadError.value = block
    refreshError.value = notice
  }
}

// 첫 성공 응답은 기준 목록이다. 조회 실패나 뒤늦은 응답으로 이미 본 당첨을 지우지 않는다.
async function checkWins() {
  let wins
  try {
    wins = await winsStore.loadForEvent(id)
  } catch {
    return
  }
  if (disposed) return
  for (const win of wins) {
    if (knownWins.has(win.winnerId)) continue
    knownWins.add(win.winnerId)
    if (initialized) {
      winNotice.value = win
      celebrations.value.push(win)
    }
  }
  initialized = true
}

function startChat() {
  if (disposed || connection) {
    return
  }
  connection = createChatConnection({
    onPersonal,
    onSessionClosed: () => {
      // 지우지 않으면 라우터가 로그인한 것으로 보고 로그인 화면 대신 홈으로 보낸다.
      session.expire()
      router.replace({ name: 'login', query: { next: route.fullPath } })
    },
    onError: () => {
      connectionError.value = '채팅 연결이 끊겼어요.'
    },
    onStateChange,
  })
  stopRoom = connection.subscribeRoom(id, onRoomMessage)
  connection.connect()
}

function onStateChange(state) {
  connected.value = state === 'connected'
  if (state === 'connected') {
    return
  }
  joined.value = false
  resetBoundary(chat)
  markUnconfirmed(chat)
}

function refresh() {
  loadEvent()
  checkWins()
}

function reconnect() {
  connectionError.value = ''
  connection.connect()
}

function onRoomMessage(message) {
  if (message.type === 'CHAT_BATCH') {
    chatBatch(chat, message.items)
    return
  }
  rooms.applyMessage(id, message)
  if (message.type === 'EVENT_ENDED') {
    return
  }
  if (decidesWinners(message)) {
    checkWins()
  }
  if (refreshesGiveaways(message)) {
    // 모든 참여자가 같은 순간 다시 읽지 않도록 조금씩 늦춘다.
    setTimeout(
      () => !disposed && loadEvent(),
      Math.random() * REFRESH_SPREAD_MS,
    )
  }
}

function onPersonal(message) {
  switch (message.type) {
    case 'ROOM_JOINED':
      if (message.roomId === id) {
        roomJoined(chat, message.fromSeq, message.recent)
        joined.value = true
        joinFailures = 0
        // 처음 읽은 뒤부터 구독 승인 전까지(재연결이면 끊긴 동안) 놓친 종료와 경품 변화는
        // 다시 보내 주지 않으니, 구독이 승인될 때마다 다시 읽는다.
        loadEvent()
        checkWins()
      }
      break
    case 'ROOM_JOIN_FAILED':
      // 경계를 정하지 못했으니 구독을 끝내고 다시 구독한다(SPEC 8.3).
      // Redis 장애 중이면 계속 실패하니 간격을 늘려 가며 다시 시도한다.
      joined.value = false
      stopRoom()
      resetBoundary(chat)
      clearTimeout(joinRetryTimer)
      joinRetryTimer = setTimeout(() => {
        if (!disposed) {
          stopRoom = connection.subscribeRoom(id, onRoomMessage)
        }
      }, joinRetryDelay(joinFailures++))
      break
    case 'CHAT_ACCEPTED':
      accepted(chat, message)
      break
    case 'CHAT_REJECTED':
      rejected(chat, message)
      if (message.reason === 'RATE_LIMITED') {
        startCooldown(message.retryAfterSeconds ?? 3)
      } else if (message.reason === 'EVENT_NOT_LIVE') {
        loadEvent()
      }
      break
  }
}

function send(text, clientMsgId = crypto.randomUUID(), sentAt = Date.now()) {
  if (!canSend.value) {
    return
  }
  sending(chat, clientMsgId, text, sentAt)
  try {
    connection.sendChat(id, text, clientMsgId)
  } catch {
    rejected(chat, { clientMsgId, reason: 'NO_RESPONSE' })
  }
}

// 응답을 못 받은 채팅은 중복 방지 기간 안이면 같은 clientMsgId와 처음 보낸 시각으로 다시 보낸다.
function resend(item) {
  if (!canSend.value) {
    return
  }
  const sameId = retryId(item)
  forget(chat, item.clientMsgId)
  if (sameId) {
    send(item.text, sameId, item.sentAt)
  } else {
    send(item.text)
  }
}

function startCooldown(seconds) {
  cooldown.value = Math.max(1, Math.ceil(seconds))
  clearInterval(cooldownTimer)
  cooldownTimer = setInterval(() => {
    cooldown.value -= 1
    if (cooldown.value <= 0) {
      cooldown.value = 0
      clearInterval(cooldownTimer)
    }
  }, 1000)
}

// 행사 시작은 방 이벤트가 없어 시작 전에는 상태를 다시 읽는다. 앞 요청이 끝난 뒤에 다음을 예약한다.
function waitForStart() {
  pollTimer = setTimeout(async () => {
    await loadEvent()
    if (disposed) {
      return
    }
    if (event.value?.status === 'LIVE') {
      startChat()
    } else if (event.value?.status === 'SCHEDULED') {
      waitForStart()
    }
  }, POLL_MS)
}

onMounted(async () => {
  await loadEvent()
  if (disposed || !event.value) {
    return
  }
  await checkWins()
  if (disposed) {
    return
  }
  if (event.value.status === 'LIVE') {
    startChat()
  } else if (event.value.status === 'SCHEDULED') {
    waitForStart()
  }
})

onUnmounted(() => {
  disposed = true
  clearTimeout(joinRetryTimer)
  clearTimeout(pollTimer)
  clearInterval(cooldownTimer)
  connection?.disconnect()
})

function bannerText(giveaway) {
  if (event.value.myRole === 'HOST')
    return '호스트의 채팅은 경품 응모에서 제외돼요.'
  if (giveaway.status === 'SCHEDULED') {
    return '곧 시작해요. 시작되면 채팅으로 응모할 수 있어요.'
  }
  return giveaway.type === 'FIRST_COME'
    ? '지금 채팅을 보내면 바로 응모돼요. 먼저 보낸 순서대로 당첨!'
    : '응모 받는 중이에요. 채팅을 보내면 응모돼요.'
}
</script>
<template>
  <div
    class="room qk-screen"
    :class="{
      'room--live': event?.status === 'LIVE',
      'qk-stage': event && event.status !== 'LIVE',
      'qk-stage--night': event?.status === 'SCHEDULED',
    }"
  >
    <PageHeader :back="roomBack(event, id)">
      <template #title>
        <div class="room__title">
          <span v-if="event?.status === 'LIVE'" class="qk-live">LIVE</span>
          <span v-else-if="event?.status === 'SCHEDULED'" class="room__state"
            >준비 중</span
          >
          <span v-else-if="event?.status === 'ENDED'" class="room__state"
            >종료</span
          >
          <span class="room__name">{{ event?.title }}</span>
        </div>
      </template>
      <template #actions><BellLink /></template>
    </PageHeader>

    <p v-if="loadError" class="room__message qk-error" role="alert">
      {{ loadError }}
      <RouterLink to="/join" class="room__link">참여 코드 입력</RouterLink>
    </p>

    <template v-else-if="event">
      <RouterLink
        v-if="winNotice && event.status === 'LIVE'"
        to="/me/wins"
        class="room__win"
      >
        <strong>축하해요! {{ winNotice.prizeName }}에 당첨됐어요</strong>
        <span>당첨함에서 확인하세요</span>
      </RouterLink>

      <section
        v-if="event.status === 'LIVE' && banner.length"
        class="room__giveaways"
      >
        <div class="room__giveaway">
          <KokArt :prize="banner[0].prizeName" motion="float" :size="66" />
          <div class="room__giveaway-top">
            <span class="qk-chip">
              {{ banner[0].type === 'FIRST_COME' ? '선착순' : '랜덤' }}
            </span>
            <span class="room__giveaway-state">
              {{ banner[0].status === 'OPEN' ? '진행 중' : '준비 중' }}
            </span>
          </div>
          <div class="room__giveaway-name">
            <strong>{{ banner[0].prizeName }}</strong>
            <span
              >{{ banner[0].effectiveCapacity ?? banner[0].capacity }}명</span
            >
          </div>
          <p>{{ bannerText(banner[0]) }}</p>
          <progress
            v-if="
              banner[0].type === 'FIRST_COME' && banner[0].effectiveCapacity
            "
            :value="banner[0].winnerCount"
            :max="banner[0].effectiveCapacity"
            aria-label="최근 조회한 당첨 인원"
          />
        </div>
        <p v-for="other in banner.slice(1)" :key="other.id" class="room__other">
          {{ other.type === 'FIRST_COME' ? '선착순' : '랜덤' }}
          {{ other.prizeName }}, {{ other.capacity }}명
        </p>
      </section>

      <p v-if="refreshError" class="room__message qk-error" role="status">
        {{ refreshError }}
        <button class="qk-btn qk-btn--secondary room__retry" @click="refresh">
          다시 불러오기
        </button>
      </p>

      <template v-if="event.status === 'LIVE'">
        <p v-if="connectionError" class="room__message qk-error" role="alert">
          {{ connectionError }}
          <button
            class="qk-btn qk-btn--secondary room__retry"
            @click="reconnect"
          >
            다시 연결
          </button>
        </p>
        <RouterLink
          v-if="answerNotice"
          class="answer-notice"
          :to="{ name: 'my-questions', params: { eventId: id } }"
        >
          <KokArt name="host" :size="38" />내 질문에 답변을 시작했어요
          <span>내 질문 보기</span></RouterLink
        >
        <ChatPanel
          :quick="event.myRole !== 'HOST' && banner[0]?.status === 'OPEN'"
          :items="items"
          :history-end="chat.historyEnd"
          :disabled="!connected || !joined"
          :cooldown="cooldown"
          @send="send"
          @resend="resend" />

        <BottomNav group="room"
      /></template>
      <main v-else-if="event.status === 'SCHEDULED'">
        <h1 class="qk-stage__title">곧 시작해요</h1>
        <p>호스트가 행사를 시작하면<br />바로 채팅에 참여할 수 있어요.</p>
        <KokScene scene="wait" class="waiting" />
        <nav>
          <RouterLink :to="{ name: 'my-questions', params: { eventId: id } }"
            >내 질문</RouterLink
          >
          <RouterLink :to="{ name: 'board', params: { eventId: id } }"
            >경품 현황</RouterLink
          >
        </nav>
      </main>
      <template v-else>
        <main>
          <p>행사가 끝났어요</p>
          <h1 class="qk-stage__title">함께해서<br />즐거웠어요</h1>
          <KokScene scene="end" class="ended" />
        </main>
        <section class="qk-sheet">
          <RouterLink
            :to="{ name: 'board', params: { eventId: id } }"
            class="qk-row"
            ><KokArt />경품 결과</RouterLink
          >
          <RouterLink to="/me/wins" class="qk-row"
            ><KokArt name="ticket" />내 당첨</RouterLink
          >
          <RouterLink
            :to="{ name: 'my-questions', params: { eventId: id } }"
            class="qk-row"
            ><KokArt name="kok" />내 질문</RouterLink
          >
          <RouterLink to="/" class="qk-btn qk-btn--ink qk-btn--block"
            >홈으로</RouterLink
          >
        </section>
      </template>
      <WinCelebration
        v-if="active && celebrations.length"
        :key="celebrations[0].winnerId"
        :win="celebrations[0]"
        @dismiss="celebrations.shift()"
      />
    </template>
  </div>
</template>
<style scoped>
.answer-notice {
  display: flex;
  gap: 6px;
  align-items: center;
  background: var(--qk-mint);
  color: var(--qk-forest);
  font-size: 14px;
  font-weight: 700;
  padding: 4px 12px;
  margin: 4px 12px;
  border-radius: 15px;
}
.answer-notice span {
  font-size: 13px;
  margin-left: auto;
  text-decoration: underline;
}
.room--live {
  height: 100dvh;
  flex: none;
  background: var(--qk-surface);
  overflow: auto;
}
.room__title {
  display: flex;
  align-items: center;
  gap: 8px;
  font-weight: 750;
  font-size: 18px;
}
.room__state {
  font-size: 13px;
  flex: none;
}
.room__name {
  white-space: nowrap;
  overflow: hidden;
  text-overflow: ellipsis;
}
.room__giveaways {
  margin: 0 12px 6px;
  max-height: 33dvh;
  overflow: auto;
  flex: none;
  border-radius: 22px;
}
.room__giveaway {
  padding: 14px 16px;
  background: var(--qk-forest);
  color: white;
  border-radius: 22px;
  display: flow-root;
}
.room__giveaway .kok {
  float: right;
}
.room__giveaway-top {
  display: flex;
  gap: 8px;
  align-items: center;
  font-size: 13px;
  color: var(--qk-green);
  font-weight: 650;
}
.qk-chip {
  background: var(--qk-green);
  color: var(--qk-ink);
  padding: 3px 8px;
  font-size: 13px;
}
.room__giveaway-name {
  margin: 6px 0;
  font-size: 21px;
  letter-spacing: -0.04em;
}
.room__giveaway-name span {
  color: var(--qk-yellow);
  font-weight: 750;
  margin-left: 6px;
}
.room__giveaway p,
.room__other {
  font-size: 14px;
  line-height: 1.45;
}
progress {
  display: block;
  border: 0;
  appearance: none;
  height: 6px;
  border-radius: 6px;
  width: 100%;
  margin-top: 10px;
  overflow: hidden;
  accent-color: var(--qk-yellow);
}
progress::-webkit-progress-bar {
  background: #ffffff38;
}
progress::-webkit-progress-value {
  background: var(--qk-yellow);
}
.room__other {
  padding: 6px 12px;
}
.room__win,
.room__message {
  margin: 4px 14px;
  padding: 12px;
  border-radius: 16px;
  background: var(--qk-surface);
}
.room__win {
  background: var(--qk-yellow);
  color: var(--qk-ink);
  font-size: 15px;
}
.room__win span {
  display: block;
  font-size: 13px;
}
.room__retry,
.room__link {
  min-height: 38px;
  margin-left: 6px;
}
.room__link {
  text-decoration: underline;
}
main {
  display: flex;
  flex-direction: column;
  flex: 1;
  padding-top: 32px;
}
main p {
  padding: 12px 24px;
  line-height: 1.5;
  font-size: 18px;
}
.waiting,
.ended {
  margin-top: auto;
  aspect-ratio: 390/365;
}
.ended {
  aspect-ratio: 390/234;
}
nav {
  display: flex;
  justify-content: space-evenly;
  margin-bottom: 24px;
}
nav a {
  padding: 12px;
}
.qk-sheet {
  color: var(--qk-text);
}
</style>
