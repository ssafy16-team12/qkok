<script setup>
import { computed, ref } from 'vue'
import { useRouter } from 'vue-router'

import KokArt from '../../components/KokArt.vue'
import HostHeader from '../../components/host/HostHeader.vue'
import { errorMessage } from '../../host/event.js'
import { useHostGiveawaysStore } from '../../stores/hostGiveaways.js'

// C20 경품 만들기(PRIZE-01·03)
const props = defineProps({ eventId: { type: String, required: true } })

const MAX_NAME = 100
const MAX_CAPACITY = 10000

const router = useRouter()
const hostGiveaways = useHostGiveawaysStore()
const type = ref('FIRST_COME')
const prizeName = ref('')
const capacity = ref(10)
const error = ref('')
const submitting = ref(false)

const nameLength = computed(() => [...prizeName.value.trim()].length)
const valid = computed(
  () =>
    nameLength.value >= 1 &&
    nameLength.value <= MAX_NAME &&
    Number.isInteger(capacity.value) &&
    capacity.value >= 1,
)

function step(delta) {
  const current = Number.isInteger(capacity.value) ? capacity.value : 1
  capacity.value = Math.min(Math.max(current + delta, 1), MAX_CAPACITY)
}

async function create() {
  if (!valid.value || submitting.value) {
    return
  }
  submitting.value = true
  error.value = ''
  try {
    const created = await hostGiveaways.create(props.eventId, {
      type: type.value,
      prizeName: prizeName.value.trim(),
      capacity: capacity.value,
    })
    router.replace({
      name: 'host-coupons',
      params: { eventId: props.eventId, giveawayId: created.id },
    })
  } catch (failure) {
    error.value = errorMessage(failure)
  } finally {
    submitting.value = false
  }
}
</script>
<template>
  <div class="host-page">
    <HostHeader
      :back="{ name: 'host-giveaways', params: { eventId } }"
      close
      title="선착순·추첨 만들기"
    />
    <form class="host-main new" @submit.prevent="create">
      <fieldset class="host-field new__types">
        <legend>당첨 방식</legend>
        <div class="new__grid">
          <button
            type="button"
            class="new__type"
            :class="{ 'new__type--on': type === 'FIRST_COME' }"
            :aria-pressed="type === 'FIRST_COME'"
            @click="type = 'FIRST_COME'"
          >
            <KokArt
              name="bell"
              :size="84"
              :motion="type === 'FIRST_COME' ? 'float' : 'none'"
            /><strong>선착순</strong>
            <span>시작 뒤 먼저 채팅한 순서대로 바로 당첨</span>
          </button>
          <button
            type="button"
            class="new__type"
            :class="{ 'new__type--on': type === 'RANDOM' }"
            :aria-pressed="type === 'RANDOM'"
            @click="type = 'RANDOM'"
          >
            <KokArt
              :size="84"
              :motion="type === 'RANDOM' ? 'float' : 'none'"
            /><strong>랜덤 추첨</strong>
            <span>응모를 마감하면 그 안에서 무작위로 뽑기</span>
          </button>
        </div>
      </fieldset>

      <div class="host-field">
        <label for="prize-name">경품 이름</label>
        <input
          id="prize-name"
          v-model="prizeName"
          class="host-input"
          maxlength="100"
          autocomplete="off"
          placeholder="예: 편의점 5천원권"
        />
      </div>

      <div class="host-field">
        <label for="capacity">당첨 인원</label>
        <div class="new__stepper">
          <button
            type="button"
            class="new__step"
            aria-label="줄이기"
            @click="step(-1)"
          >
            −
          </button>
          <input
            id="capacity"
            v-model.number="capacity"
            class="host-input new__capacity"
            type="number"
            inputmode="numeric"
            min="1"
            :max="MAX_CAPACITY"
          />
          <button
            type="button"
            class="new__step"
            aria-label="늘리기"
            @click="step(1)"
          >
            +
          </button>
        </div>
      </div>

      <div class="host-note">
        <span>
          {{
            type === 'FIRST_COME'
              ? '쿠폰을 한 장 이상 등록해야 시작할 수 있어요.'
              : '랜덤 추첨은 만들면 바로 응모를 받아요. 마감 전까지 쿠폰을 등록해 주세요.'
          }}
          실제 당첨 인원은 당첨 인원과 쿠폰 수 중 적은 쪽이에요.
        </span>
      </div>

      <p v-if="error" class="qk-error" role="alert">{{ error }}</p>
      <div class="host-spacer" />
      <button
        class="qk-btn qk-btn--ink qk-btn--block"
        type="submit"
        :disabled="!valid || submitting"
      >
        {{ submitting ? '만드는 중…' : '만들고 쿠폰 등록하기' }}
      </button>
    </form>
  </div>
</template>

<style scoped>
.new {
  gap: 24px;
  padding: 20px 16px 24px;
}

.new__types {
  margin: 0;
  padding: 0;
  border: 0;
}

.new__types legend {
  padding: 0;
  margin-bottom: 10px;
  font-size: 17px;
  font-weight: 700;
  color: var(--qk-text-sub);
}

.new__grid {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: 8px;
}

.new__type {
  background: var(--qk-surface);
  border: 1px solid var(--qk-line);
  border-radius: var(--qk-radius);
  padding: 14px;
  display: flex;
  flex-direction: column;
  gap: 4px;
  text-align: left;
  color: var(--qk-text);
  font: inherit;
  cursor: pointer;
}

.new__type strong {
  font-size: 21px;
}

.new__type span {
  font-size: 14px;
  color: var(--qk-text-muted);
  line-height: 1.4;
}

.new__type--on {
  background: var(--qk-green);
  border-color: var(--qk-ink);
}

.new__type--on strong {
  color: var(--qk-ink);
}

.new__type--on span {
  color: var(--qk-forest);
}

.new__stepper {
  display: flex;
  align-items: center;
  gap: 8px;
}

.new__step {
  width: 52px;
  height: 52px;
  flex-shrink: 0;
  background: var(--qk-surface);
  color: var(--qk-text);
  border: 1px solid var(--qk-line);
  border-radius: var(--qk-radius);
  font: inherit;
  font-size: 22px;
  cursor: pointer;
}

.new__capacity {
  flex-grow: 1;
  min-width: 0;
  font-size: 18px;
  font-weight: 700;
  text-align: center;
}
.kok {
  align-self: center;
}
.new__type {
  border-radius: 22px;
}
.new__types {
  min-width: 0;
}
</style>
