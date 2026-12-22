<script setup>
import { computed, onMounted, onUnmounted, reactive, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'

import { api } from '../api/http.js'
import { expireSession, session } from '../auth/session.js'
import { createChatConnection } from '../chat/connection.js'
import BellLink from '../components/BellLink.vue'
import ChatPanel from '../components/ChatPanel.vue'
import PageHeader from '../components/PageHeader.vue'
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
  applyRoomEvent,
  bannerGiveaways,
  decidesWinners,
  reconcile,
  refreshesGiveaways,
} from '../participant/giveaways.js'
import { roomBack } from '../participant/backLinks.js'
import { loadFailure } from '../participant/roomLoad.js'

// 행사방(C5, C6, C13, C14). 행사 상태 복원(ROOM-06), 채팅(CHAT-01, 02, 12), 경품 배너(PRIZE-04, 05).
// 라우트가 바뀌면 AppRoot가 화면을 새로 만들므로 id는 이 화면 동안 고정이다.
const route = useRoute()
const router = useRouter()
const id = Number(route.params.eventId)
const POLL_MS = 5000
const REFRESH_SPREAD_MS = 3000

const event = ref(null)
const loadError = ref('')
// 이미 보이는 채팅방을 다시 읽다 실패하면 화면은 두고 안내와 다시 불러오기만 보인다.
const refreshError = ref('')
const giveaways = ref([])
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
// 행사를 다시 읽는 동안 도착한 방 이벤트. 응답에 덧씌운다.
const loading = new Set()
let knownWins = new Set()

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
  const during = []
  loading.add(during)
  try {
    const loaded = await api.get(`/api/events/${id}`)
    if (disposed) {
      return
    }
    const ended = during.some((message) => message.type === 'EVENT_ENDED')
    event.value = ended ? { ...loaded, status: 'ENDED' } : loaded
    giveaways.value = reconcile(loaded.activeGiveaways, during)
    loadError.value = ''
    refreshError.value = ''
  } catch (failure) {
    if (disposed) {
      return
    }
    const { block, notice } = loadFailure(failure, event.value !== null)
    loadError.value = block
    refreshError.value = notice
  } finally {
    loading.delete(during)
  }
}

async function myWins() {
  try {
    return await api.get(`/api/me/wins?eventId=${id}`)
  } catch {
    return []
  }
}

async function checkWins() {
  const wins = await myWins()
  if (disposed) {
    return
  }
  const fresh = wins.find((win) => !knownWins.has(win.winnerId))
  knownWins = new Set(wins.map((win) => win.winnerId))
  if (fresh) {
    winNotice.value = fresh
  }
}

function startChat() {
  if (disposed || connection) {
    return
  }
  connection = createChatConnection({
    onPersonal,
    onSessionClosed: () => {
      // 지우지 않으면 라우터가 로그인한 것으로 보고 로그인 화면 대신 홈으로 보낸다.
      expireSession()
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
  for (const during of loading) {
    during.push(message)
  }
  if (message.type === 'EVENT_ENDED') {
    event.value = { ...event.value, status: 'ENDED' }
    return
  }
  const next = applyRoomEvent(giveaways.value, message)
  if (next) {
    giveaways.value = next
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
        roomJoined(chat, message.fromSeq)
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
  knownWins = new Set((await myWins()).map((win) => win.winnerId))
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
  if (giveaway.status === 'SCHEDULED') {
    return '곧 시작해요. 시작되면 채팅으로 응모할 수 있어요.'
  }
  return giveaway.type === 'FIRST_COME'
    ? '지금 채팅을 보내면 바로 응모돼요. 먼저 보낸 순서대로 당첨!'
    : '응모 받는 중이에요. 채팅을 보내면 응모돼요.'
}
</script>

<template>
  <div class="room">
    <PageHeader :back="roomBack(event, id)">
      <template #title>
        <div class="room__title">
          <span v-if="event?.status === 'LIVE'" class="room__live">LIVE</span>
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
      <nav class="room__nav">
        <RouterLink :to="`/events/${id}/board`">경품 현황</RouterLink>
        <RouterLink :to="`/events/${id}/questions`">내 질문</RouterLink>
      </nav>

      <RouterLink v-if="winNotice" to="/me/wins" class="room__win">
        <strong>축하해요! {{ winNotice.prizeName }}에 당첨됐어요</strong>
        <span>눌러서 쿠폰을 확인하세요</span>
      </RouterLink>

      <section
        v-if="event.status === 'LIVE' && banner.length"
        class="room__giveaways"
      >
        <div class="room__giveaway qk-card">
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
        <ChatPanel
          :items="items"
          :disabled="!connected || !joined"
          :cooldown="cooldown"
          @send="send"
          @resend="resend"
        />
      </template>

      <main v-else-if="event.status === 'SCHEDULED'" class="room__center">
        <h2>곧 행사가 시작돼요</h2>
        <p class="qk-muted">
          호스트가 시작하면 채팅을 보낼 수 있어요.<br />이 화면에서 기다려
          주세요.
        </p>
      </main>

      <main v-else class="room__center">
        <h2>행사가 끝났어요</h2>
        <p class="qk-muted">
          참여해 주셔서 고마워요.<br />결과와 내 기록은 계속 볼 수 있어요.
        </p>
        <RouterLink :to="`/events/${id}/board`" class="qk-card room__end-link"
          >경품 결과</RouterLink
        >
        <RouterLink to="/me/wins" class="qk-card room__end-link"
          >내 당첨</RouterLink
        >
        <RouterLink
          :to="`/events/${id}/questions`"
          class="qk-card room__end-link"
          >내 질문</RouterLink
        >
      </main>
    </template>
  </div>
</template>

<style scoped>
.room {
  height: 100dvh;
  display: flex;
  flex-direction: column;
}

.room__title {
  display: flex;
  align-items: center;
  gap: 6px;
  min-width: 0;
}

.room__live {
  padding: 2px 6px;
  border-radius: 4px;
  background: var(--qk-accent);
  color: var(--qk-on-accent);
  font-size: 11px;
  font-weight: 700;
}

.room__state {
  padding: 1px 6px;
  border: 1px solid var(--qk-line-strong);
  border-radius: 4px;
  color: var(--qk-text-sub);
  font-size: 11px;
  font-weight: 700;
}

.room__name {
  overflow: hidden;
  font-size: 16px;
  font-weight: 600;
  white-space: nowrap;
  text-overflow: ellipsis;
}

.room__nav {
  display: flex;
  gap: 8px;
  padding: 10px 16px 0;
}

.room__nav a {
  height: 34px;
  padding: 0 14px;
  display: flex;
  align-items: center;
  border-radius: 24px;
  background: var(--qk-surface);
  color: var(--qk-text-sub);
  font-size: 14px;
}

.room__win {
  margin: 10px 16px 0;
  padding: 14px 16px;
  display: flex;
  flex-direction: column;
  gap: 4px;
  border-radius: var(--qk-radius);
  background: var(--qk-accent);
  color: var(--qk-on-accent);
}

.room__win span {
  font-size: 13px;
  font-weight: 500;
}

.room__giveaways {
  flex-shrink: 0;
  padding: 10px 16px;
  display: flex;
  flex-direction: column;
  gap: 8px;
  border-bottom: 1px solid var(--qk-surface);
}

.room__giveaway {
  display: flex;
  flex-direction: column;
  gap: 8px;
  border: 1px solid var(--qk-accent-tint);
}

.room__giveaway-top,
.room__giveaway-name {
  display: flex;
  align-items: center;
  justify-content: space-between;
}

.room__giveaway-state {
  color: var(--qk-accent-text);
  font-size: 13px;
  font-weight: 600;
}

.room__giveaway-name strong {
  font-size: 18px;
}

.room__giveaway p {
  margin: 0;
  color: var(--qk-text-sub);
  font-size: 14px;
  line-height: 1.4;
}

.room__other {
  margin: 0;
  padding: 10px 14px;
  border-radius: var(--qk-radius);
  background: var(--qk-surface-low);
  font-size: 14px;
}

.room__message {
  margin: 12px 16px;
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 10px;
  font-size: 14px;
}

.room__link {
  color: var(--qk-accent-text);
  font-weight: 600;
}

.room__retry {
  height: 36px;
  font-size: 14px;
}

.room__center {
  flex-grow: 1;
  display: flex;
  flex-direction: column;
  align-items: stretch;
  justify-content: center;
  gap: 12px;
  padding: 24px 16px;
  text-align: center;
}

.room__center h2 {
  margin: 0;
  font-size: 22px;
}

.room__center p {
  margin: 0 0 12px;
  line-height: 1.5;
}

.room__end-link {
  text-align: left;
  font-size: 15px;
  font-weight: 600;
}
</style>
