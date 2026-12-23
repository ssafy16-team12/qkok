<script setup>
import { computed, ref } from 'vue'

import BottomNav from '../../components/BottomNav.vue'
import KokArt from '../../components/KokArt.vue'
import HostHeader from '../../components/host/HostHeader.vue'
import { errorMessage } from '../../host/event.js'
import { useHostGiveawayList } from '../../host/giveaways.js'
import { giveawayCard } from '../../host/model.js'
import { useHostGiveawaysStore } from '../../stores/hostGiveaways.js'

// C19 선착순·추첨(PRIZE-02·04·08)
const props = defineProps({ eventId: { type: String, required: true } })

const {
  cards,
  loaded,
  live,
  error: loadError,
  refresh,
} = useHostGiveawayList(props.eventId)
const hostGiveaways = useHostGiveawaysStore()
const error = ref('')
const busy = ref(null)
const views = computed(() =>
  cards.value.map((card) => giveawayCard(card, { roomLive: live.value })),
)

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
      title="선착순·추첨"
    >
      <template #action>
        <RouterLink
          v-if="live && !loadError"
          :to="{ name: 'host-giveaway-new', params: { eventId } }"
          class="qk-btn qk-btn--ink giveaways__add"
        >
          + 새로 만들기
        </RouterLink>
      </template>
    </HostHeader>

    <main class="host-main">
      <p v-if="loadError" class="qk-error" role="alert">{{ loadError }}</p>
      <p v-else-if="!loaded" role="status">목록을 불러오고 있어요</p>
      <template v-else>
        <p v-if="error" class="qk-error" role="alert">{{ error }}</p>
        <p v-if="!live" class="qk-muted">
          행사가 진행 중일 때만 선착순·추첨을 만들고 시작할 수 있어요
        </p>
        <p v-else-if="views.length === 0" class="qk-muted giveaways__empty">
          <KokArt :size="138" /><br />선착순이나 랜덤 추첨을 만들어 보세요.
        </p>

        <article
          v-for="(view, index) in views"
          :key="view.id"
          class="qk-card giveaways__card"
          :class="{ featured: index === 0 }"
        >
          <div class="giveaways__meta">
            <span
              class="host-tag"
              :class="{ 'host-tag--muted': !view.active }"
              >{{ view.typeLabel }}</span
            >
            <span v-if="view.active" class="giveaways__live">
              <span class="giveaways__dot" aria-hidden="true" />{{
                view.statusLabel
              }}
            </span>
            <span v-else class="giveaways__status">{{ view.statusLabel }}</span>
          </div>
          <strong class="giveaways__name">{{ view.prizeName }}</strong>

          <div v-if="index === 0" class="prizes">
            <KokArt
              :name="view.action?.kind === 'start' ? 'sleep' : 'kok'"
              size="38%"
            />
            <KokArt :prize="view.prizeName" size="48%" motion="float" />
          </div>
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

          <div v-if="view.action" class="giveaways__actions">
            <button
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
              v-if="view.canManageCoupons && view.availableCoupons === 0"
              :to="{
                name: 'host-coupons',
                params: { eventId, giveawayId: view.id },
              }"
              class="host-btn-outline giveaways__btn"
            >
              쿠폰 등록
            </RouterLink>
          </div>
        </article>

        <p v-if="live" class="giveaways__footnote">
          선착순은 한 번에 하나만 진행할 수 있어요
        </p>
      </template>
    </main>
    <BottomNav group="host" />
  </div>
</template>

<style scoped>
.giveaways__add {
  min-height: 40px;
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

.featured {
  background: var(--qk-forest);
  color: white;
  --qk-text: white;
  --qk-text-sub: white;
  --qk-text-muted: #d3e9d7;
  --qk-accent-text: var(--qk-green);
  --qk-danger: #ffd3c0;
  --qk-line-strong: #bbdac7;
}
.featured .giveaways__name {
  font-size: 30px;
  letter-spacing: -0.04em;
}
.featured .giveaways__detail,
.featured .giveaways__row {
  font-size: 16px;
  font-weight: 650;
}
.featured .qk-btn:not(:disabled),
.featured .giveaways__bar div {
  background: var(--qk-yellow);
  color: var(--qk-ink);
}
.featured .host-btn-outline {
  background: transparent;
  border-color: #ffffff80;
  color: white;
}
.prizes {
  display: flex;
  justify-content: space-around;
  align-items: flex-end;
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
  min-height: 48px;
  padding: 0 8px;
  font-size: 15px;
}

.giveaways__footnote {
  margin: 0 4px;
  font-size: 12px;
  color: var(--qk-text-muted);
  line-height: 1.5;
}
</style>
