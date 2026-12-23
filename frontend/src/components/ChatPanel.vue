<script setup>
import {
  computed,
  nextTick,
  onActivated,
  onMounted,
  onUnmounted,
  ref,
  watch,
} from 'vue'
import { onBeforeRouteLeave } from 'vue-router'

import { atBottom, scrollsTo } from '../participant/chatScroll.js'
import { scrollChange, scrollKey } from '../participant/chatState.js'
import KokArt from './KokArt.vue'

// 채팅 목록과 입력창(C5, C6). 상태 관리는 화면(RoomPage)이 하고 여기는 보여 주기만 한다.
const props = defineProps({
  quick: Boolean,
  historyEnd: { type: Number, default: null },
  items: { type: Array, required: true },
  disabled: { type: Boolean, default: false },
  cooldown: { type: Number, default: 0 },
})
const emit = defineEmits(['send', 'resend'])

const MAX_LENGTH = 500
const REASONS = {
  RATE_LIMITED: '너무 빨리 보냈어요',
  EVENT_NOT_LIVE: '지금은 채팅할 수 없어요',
  TOO_LONG: '500자까지 보낼 수 있어요',
  INVALID_REQUEST: '보낼 수 없는 내용이에요',
  NOT_JOINED: '입장한 행사에서만 보낼 수 있어요',
  TEMPORARILY_UNAVAILABLE: '잠시 뒤 다시 보내 주세요',
  NO_RESPONSE: '전송 결과를 확인하지 못했어요',
}

const text = ref('')
const list = ref(null)
const length = computed(() => [...text.value].length)
const canSend = computed(
  () =>
    !props.disabled &&
    props.cooldown === 0 &&
    text.value.trim() !== '' &&
    length.value <= MAX_LENGTH,
)

function submit() {
  if (!canSend.value) {
    return
  }
  emit('send', text.value.trim())
  text.value = ''
}

function reasonText(reason) {
  return REASONS[reason] ?? '보내지 못했어요'
}

// 새 채팅이 오면 맨 아래를 따라가는 중일 때만, 내가 보내거나 내 채팅 상태가 바뀌면 항상 맨 아래로 내린다.
// 따라가는 중인지는 사용자의 스크롤로만 정하고, 위에 배너가 생기거나 사라져 목록 크기가 바뀌면 맨 아래를 다시 맞춘다.
const key = computed(() => scrollKey(props.items))
let following = true
let resizes = null

function toBottom() {
  list.value?.scrollTo({ top: list.value.scrollHeight })
}

function onScroll() {
  if (!list.value?.isConnected) return
  following = atBottom(list.value)
}

// KeepAlive가 목록을 DOM에서 떼면 스크롤 위치가 초기화된다.
// 앞쪽 채팅이 300건 한도로 밀려나도 같은 줄을 찾도록, 떠날 때만 보이는 첫 행을 기억한다.
let reading = null
onBeforeRouteLeave(() => {
  if (following) return
  const top = list.value.getBoundingClientRect().top
  for (const row of list.value.children) {
    const rect = row.getBoundingClientRect()
    if (rect.bottom > top) {
      reading = { row, offset: rect.top - top }
      break
    }
  }
})

onActivated(() => {
  if (reading) {
    const { row, offset } = reading
    const el = list.value
    el.scrollTop = el.contains(row)
      ? el.scrollTop +
        row.getBoundingClientRect().top -
        el.getBoundingClientRect().top -
        offset
      : 0
    reading = null
  } else if (following) {
    toBottom()
  }
})

watch(key, async (after, before) => {
  const change = scrollChange(before ?? '', after)
  await nextTick()
  if (scrollsTo(change, following)) {
    toBottom()
  }
})

onMounted(() => {
  resizes = new ResizeObserver(() => following && toBottom())
  resizes.observe(list.value)
})

onUnmounted(() => resizes?.disconnect())

function nameColor(name) {
  let hash = 0
  for (const char of name ?? '') hash = (hash * 31 + char.codePointAt(0)) % 360
  return { '--hue': hash }
}
</script>
<template>
  <section class="chat">
    <ol
      ref="list"
      class="chat__list"
      aria-live="polite"
      @scroll.passive="onScroll"
    >
      <template v-for="item in items" :key="item.seq ?? item.clientMsgId">
        <li
          class="chat__item"
          :class="{ 'chat__item--mine': item.mine || item.clientMsgId }"
        >
          <template v-if="item.mine || item.clientMsgId">
            <span
              class="chat__bubble"
              :class="{ 'chat__bubble--failed': item.status === 'failed' }"
            >
              {{ item.text }}
            </span>
            <span v-if="item.status === 'sending'" class="chat__meta"
              >보내는 중</span
            >
            <span
              v-else-if="item.status === 'failed'"
              class="chat__meta qk-error"
            >
              <KokArt name="offline" :size="44" />{{ reasonText(item.reason) }}
              <button
                class="chat__retry"
                :disabled="disabled || cooldown > 0"
                @click="emit('resend', item)"
              >
                다시 보내기
              </button>
            </span>
          </template>
          <template v-else>
            <span class="chat__body">
              <span class="chat__name" :style="nameColor(item.nickname)">{{
                item.nickname
              }}</span>
              <span class="chat__text">{{ item.text }}</span>
            </span>
          </template>
        </li>
        <li v-if="item.seq === historyEnd" class="chat__boundary">
          여기까지 이전 채팅
        </li>
      </template>
    </ol>
    <p v-if="cooldown > 0" class="chat__cooldown" role="status">
      채팅을 너무 빨리 보냈어요. <b>{{ cooldown }}초</b> 뒤에 다시 보낼 수
      있어요
    </p>
    <form class="chat__form" @submit.prevent="submit">
      <label for="chat-input" class="chat__sr">채팅 입력</label>
      <input
        id="chat-input"
        v-model="text"
        class="chat__input"
        autocomplete="off"
        :placeholder="disabled ? '연결하는 중이에요' : '채팅을 입력하세요'"
        :disabled="disabled"
      />
      <button
        class="qk-btn qk-btn--ink chat__send"
        :disabled="!canSend"
        aria-label="보내기"
      >
        <template v-if="cooldown > 0">{{ cooldown }}초</template>
        <svg
          v-else
          width="24"
          height="24"
          viewBox="0 0 24 24"
          fill="none"
          stroke="currentColor"
          stroke-width="2.3"
          stroke-linecap="round"
          stroke-linejoin="round"
          aria-hidden="true"
        >
          <path d="M12 20V4m-7 7 7-7 7 7" />
        </svg>
      </button>
      <button
        v-if="quick"
        type="button"
        class="qk-btn qk-btn--yellow"
        :disabled="disabled || cooldown > 0"
        @click="emit('send', '저요!')"
      >
        저요!
      </button>
    </form>
    <p v-if="length > MAX_LENGTH" class="chat__limit qk-error">
      500자까지 보낼 수 있어요 ({{ length }}자)
    </p>
  </section>
</template>

<style scoped>
.chat {
  flex-grow: 1;
  min-height: 0;
  display: flex;
  flex-direction: column;
}

.chat__list {
  flex-grow: 1;
  min-height: 0;
  margin: 0;
  padding: 14px 16px;
  overflow-y: auto;
  list-style: none;
  display: flex;
  flex-direction: column;
  gap: 14px;
}

.chat__boundary {
  display: flex;
  align-items: center;
  gap: 10px;
  font-size: 0.8rem;
  color: var(--qk-text-muted);
}

.chat__boundary::before,
.chat__boundary::after {
  content: '';
  flex: 1;
  border-top: 1px solid var(--qk-line-strong);
}

.chat__item {
  display: flex;
  gap: 10px;
}

/* 채팅이 적을 때도 입력창 쪽(아래)부터 쌓이게 한다. */
.chat__item:first-child {
  margin-top: auto;
}

.chat__item--mine {
  flex-direction: column;
  align-items: flex-end;
  gap: 4px;
}

.chat__body {
  min-width: 0;
  line-height: 1.55;
}
.chat__name {
  font-weight: 750;
  color: hsl(var(--hue) 65% 32%);
  margin-right: 8px;
}
:global(:root[data-theme='dark'] .chat__name) {
  color: hsl(var(--hue) 75% 76%);
}
@media (prefers-color-scheme: dark) {
  :global(:root:not([data-theme='light']) .chat__name) {
    color: hsl(var(--hue) 75% 76%);
  }
}
.chat__text {
  font-size: 15px;
  line-height: 1.4;
  overflow-wrap: anywhere;
}

.chat__bubble {
  max-width: 75%;
  padding: 9px 14px;
  border-radius: 16px 16px 4px 16px;
  background: var(--qk-mint);
  color: var(--qk-on-accent);
  font-size: 15px;
  line-height: 1.4;
  overflow-wrap: anywhere;
}

.chat__bubble--failed {
  border: 1px dashed var(--qk-line-strong);
  background: var(--qk-surface);
  color: var(--qk-text-sub);
}

.chat__meta {
  display: flex;
  align-items: center;
  gap: 6px;
  color: var(--qk-text-muted);
  font-size: 12px;
}

.chat__retry {
  height: 28px;
  padding: 0 10px;
  border: 0;
  border-radius: 4px;
  background: var(--qk-secondary-bg);
  color: var(--qk-on-secondary);
  font: inherit;
  font-size: 12px;
}

.chat__cooldown {
  margin: 0 16px 10px;
  padding: 12px 14px;
  border-radius: var(--qk-radius);
  background: var(--qk-surface);
  color: var(--qk-text-sub);
  font-size: 14px;
}

.chat__cooldown b {
  color: var(--qk-text);
}

.chat__form {
  display: flex;
  gap: 8px;
  padding: 10px 12px;
  background: var(--qk-surface);
}

.chat__sr {
  position: absolute;
  width: 1px;
  height: 1px;
  overflow: hidden;
  clip: rect(0 0 0 0);
}

.chat__input {
  flex-grow: 1;
  min-width: 0;
  height: 50px;
  padding: 0 14px;
  border: 0;
  border-radius: var(--qk-radius);
  background: var(--qk-secondary-bg);
  color: var(--qk-text);
  font: inherit;
  font-size: 16px;
}

.chat__send {
  font-variant-numeric: tabular-nums;
}

.chat__limit {
  margin: 0 16px 10px;
  font-size: 12px;
}
.chat__form button {
  padding: 0 12px;
  min-height: 50px;
  flex: none;
}
.chat__meta.qk-error {
  background: var(--qk-ink);
  color: white;
  padding: 6px 10px;
  border-radius: 14px;
  font-size: 14px;
}
.chat__retry {
  flex: none;
  height: 40px;
  border-radius: 10px;
  font-size: 13px;
}
.chat__list {
  min-height: 48px;
}
</style>
