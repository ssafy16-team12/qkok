<script setup>
import { computed, ref } from 'vue'

import HostHeader from '../../components/host/HostHeader.vue'
import { errorMessage, useHostEvent } from '../../host/event.js'
import { useLiveRefresh } from '../../host/live.js'
import { giveawayCard, sortGiveaways } from '../../host/model.js'
import { useHostGiveawaysStore } from '../../stores/hostGiveaways.js'

// C19 경품 운영(PRIZE-02·04·08)
const props = defineProps({ eventId: { type: String, required: true } })

const { problem, load: loadEvent, live } = useHostEvent(props.eventId)
const hostGiveaways = useHostGiveawaysStore()
const cards = computed(() => hostGiveaways.list(props.eventId))
// 대시보드에서 이미 읽었으면 그 목록을 먼저 보인다.
const loaded = ref(hostGiveaways.loaded(props.eventId))
const error = ref('')
const busy = ref(null)

const views = computed(() =>
  sortGiveaways(cards.value).map((card) =>
    giveawayCard(card, { roomLive: live.value }),
  ),
)

async function load() {
  await loadEvent()
  if (problem.value) {
    return
  }
  try {
    await hostGiveaways.load(props.eventId)
    loaded.value = true
  } catch (failure) {
    error.value = errorMessage(failure)
  }
}

const { refresh } = useLiveRefresh(load, { roomId: props.eventId })

async function act(view) {
  if (busy.value !== null || !view.action || view.action.disabled) {
    return
  }
  if (
    view.action.kind === 'close' &&
    !window.confirm(
      `${view.prizeName} 응모를 마감할까요? 마감 순간까지 채팅한 참여자 중에서 추첨해요.`,
    )
  ) {
    return
  }
  busy.value = view.id
  error.value = ''
  try {
    if (view.action.kind === 'start') {
      await hostGiveaways.start(view.id)
    } else {
      await hostGiveaways.close(view.id)
    }
    await refresh()
  } catch (failure) {
    error.value = errorMessage(failure)
  } finally {
    busy.value = null
  }
}
</script>

<template>
  <div class="host-page">
    <HostHeader
      :back="{ name: 'host-event', params: { eventId } }"
      title="경품 운영"
    >
      <template #action>
        <RouterLink
          v-if="live"
          :to="{ name: 'host-giveaway-new', params: { eventId } }"
          class="qk-btn giveaways__add"
        >
          + 경품 추가
        </RouterLink>
      </template>
    </HostHeader>

    <main class="host-main">
      <p v-if="problem" class="qk-error" role="alert">{{ problem }}</p>
      <p v-if="error" class="qk-error" role="alert">{{ error }}</p>
      <p v-if="!problem && !live && loaded" class="qk-muted">
        행사가 진행 중일 때만 경품을 만들고 시작할 수 있어요
      </p>
      <p v-if="loaded && views.length === 0" class="qk-muted giveaways__empty">
        아직 경품이 없어요. 경품을 추가해 보세요.
      </p>

      <article
        v-for="view in views"
        :key="view.id"
        class="qk-card giveaways__card"
        :class="{ 'giveaways__card--active': view.active }"
      >
        <div class="giveaways__meta">
          <span class="host-tag" :class="{ 'host-tag--muted': !view.active }">{{
            view.typeLabel
          }}</span>
          <span v-if="view.active" class="giveaways__live">
            <span class="giveaways__dot" aria-hidden="true" />{{
              view.statusLabel
            }}
          </span>
          <span v-else class="giveaways__status">{{ view.statusLabel }}</span>
        </div>
        <strong class="giveaways__name">{{ view.prizeName }}</strong>

        <template v-if="view.progress !== null">
          <div
            class="giveaways__bar"
            role="progressbar"
            :aria-valuenow="Math.round(view.progress * 100)"
            aria-valuemin="0"
            aria-valuemax="100"
          >
            <div :style="{ width: `${view.progress * 100}%` }" />
          </div>
          <div class="giveaways__row">
            <span>{{ view.detail }}</span>
            <strong>{{ view.winners }}명 당첨</strong>
          </div>
          <span class="giveaways__note">{{ view.note }}</span>
        </template>
        <span v-else class="giveaways__detail">{{ view.detail }}</span>

        <span v-if="view.warning" class="qk-error giveaways__detail">{{
          view.warning
        }}</span>

        <div
          v-if="view.action || view.canManageCoupons"
          class="giveaways__actions"
        >
          <button
            v-if="view.action"
            class="qk-btn giveaways__btn"
            :class="{
              'qk-btn--secondary':
                view.action.kind === 'start' && view.action.disabled,
            }"
            :disabled="view.action.disabled || busy !== null"
            @click="act(view)"
          >
            {{ busy === view.id ? '처리 중…' : view.action.label }}
          </button>
          <RouterLink
            v-if="view.canManageCoupons"
            :to="{
              name: 'host-coupons',
              params: { eventId, giveawayId: view.id },
            }"
            class="host-btn-outline giveaways__btn"
          >
            {{ view.warning ? '쿠폰 등록' : '쿠폰 관리' }}
          </RouterLink>
        </div>
      </article>

      <p class="giveaways__footnote">
        선착순은 한 번에 하나만 진행할 수 있어요
      </p>
    </main>
  </div>
</template>

<style scoped>
.giveaways__add {
  height: 36px;
  padding: 0 12px;
  font-size: 14px;
}

.giveaways__empty {
  margin: 24px 0;
  text-align: center;
  font-size: 14px;
}

.giveaways__card {
  padding: 16px;
  display: flex;
  flex-direction: column;
  gap: 10px;
  border: 1px solid transparent;
}

.giveaways__card--active {
  border-color: var(--qk-accent-text, var(--qk-accent));
}

.giveaways__meta {
  display: flex;
  align-items: center;
  justify-content: space-between;
}

.giveaways__live {
  display: flex;
  align-items: center;
  gap: 6px;
  font-size: 13px;
  font-weight: 600;
  color: var(--qk-accent-text, var(--qk-accent));
}

.giveaways__dot {
  width: 7px;
  height: 7px;
  border-radius: 50%;
  background: var(--qk-accent);
  animation: blink 1.2s linear infinite;
}

@keyframes blink {
  50% {
    opacity: 0.35;
  }
}

@media (prefers-reduced-motion: reduce) {
  .giveaways__dot {
    animation: none;
  }
}

.giveaways__status {
  font-size: 13px;
  color: var(--qk-text-sub);
}

.giveaways__name {
  font-size: 17px;
  font-weight: 700;
  overflow-wrap: anywhere;
}

.giveaways__bar {
  height: 6px;
  border-radius: 3px;
  background: var(--qk-line);
  overflow: hidden;
}

.giveaways__bar div {
  height: 100%;
  background: var(--qk-accent);
}

.giveaways__row {
  display: flex;
  justify-content: space-between;
  font-size: 13px;
  color: var(--qk-text-sub);
}

.giveaways__row strong {
  color: var(--qk-text);
}

.giveaways__note {
  font-size: 12px;
  color: var(--qk-text-muted);
}

.giveaways__detail {
  font-size: 13px;
  color: var(--qk-text-sub);
}

.giveaways__detail.qk-error {
  color: var(--qk-danger);
}

.giveaways__actions {
  display: flex;
  gap: 8px;
}

.giveaways__btn {
  flex: 1 1 0;
  height: 44px;
  font-size: 15px;
}

.giveaways__footnote {
  margin: 0 4px;
  font-size: 12px;
  color: var(--qk-text-muted);
  line-height: 1.5;
}
</style>
