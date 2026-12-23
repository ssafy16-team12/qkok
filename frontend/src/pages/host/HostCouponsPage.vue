<script setup>
import { computed, onBeforeUnmount, ref } from 'vue'
import { useRoute } from 'vue-router'

import KokArt from '../../components/KokArt.vue'
import HostHeader from '../../components/host/HostHeader.vue'
import { errorMessage, useHostEvent } from '../../host/event.js'
import { useLiveRefresh } from '../../host/live.js'
import {
  couponPermissions,
  couponRow,
  earliestExpiry,
  localDateInput,
} from '../../host/model.js'
import { useCouponsStore } from '../../stores/coupons.js'
import { useHostGiveawaysStore } from '../../stores/hostGiveaways.js'

// C21 쿠폰 등록(GIFT-01·02·03)
const props = defineProps({
  eventId: { type: String, required: true },
  giveawayId: { type: String, required: true },
})

const route = useRoute()
const backName = computed(() =>
  route.query.from === 'coupons' ? 'host-coupon-list' : 'host-giveaways',
)

const ACCEPT = 'image/png,image/jpeg'

const { problem, load: loadEvent } = useHostEvent(props.eventId)
const hostGiveaways = useHostGiveawaysStore()
const coupons = useCouponsStore()
const giveaway = computed(() =>
  hostGiveaways.find(props.eventId, props.giveawayId),
)
const stock = computed(() => coupons.stock(props.giveawayId))
const file = ref(null)
const preview = ref('')
const code = ref('')
const expiresOn = ref('')
const error = ref('')
const notice = ref('')
const submitting = ref(false)
const deleting = ref(null)
const fileInput = ref(null)

// 등록과 삭제 가능 여부를 나눈다. 끝난 경품도 남은 미배정 쿠폰은 지울 수 있다.
const permissions = computed(() =>
  giveaway.value
    ? couponPermissions(giveaway.value)
    : { canRegister: false, canDelete: false, reason: '' },
)
const locked = computed(() => !permissions.value.canRegister)
const rows = computed(() =>
  stock.value.coupons.map((coupon) => couponRow(coupon)),
)
const assignedCount = computed(
  () =>
    stock.value.coupons.filter((coupon) => coupon.status !== 'AVAILABLE')
      .length,
)
const earliest = computed(() => earliestExpiry(stock.value.coupons))
const valid = computed(
  () => file.value !== null && code.value.trim().length > 0,
)
const today = localDateInput(new Date())

async function load() {
  await loadEvent()
  if (problem.value) {
    return
  }
  try {
    await Promise.all([
      hostGiveaways.load(props.eventId),
      coupons.load(props.giveawayId),
    ])
  } catch (failure) {
    error.value = errorMessage(failure)
  }
}

const { refresh } = useLiveRefresh(load, { roomId: props.eventId })

function pick(event) {
  const [picked] = event.target.files
  if (preview.value) {
    URL.revokeObjectURL(preview.value)
  }
  file.value = picked ?? null
  preview.value = picked ? URL.createObjectURL(picked) : ''
}

function resetForm() {
  if (preview.value) {
    URL.revokeObjectURL(preview.value)
  }
  file.value = null
  preview.value = ''
  code.value = ''
  if (fileInput.value) {
    fileInput.value.value = ''
  }
}

async function register() {
  if (!valid.value || submitting.value || locked.value) {
    return
  }
  submitting.value = true
  error.value = ''
  notice.value = ''
  try {
    const result = await coupons.register(
      props.giveawayId,
      [{ file: file.value, code: code.value }],
      expiresOn.value,
    )
    if (result.duplicates.length > 0) {
      error.value = '이미 등록된 쿠폰 코드예요.'
    } else {
      notice.value = '쿠폰을 등록했어요'
      resetForm()
    }
    await refresh()
  } catch (failure) {
    error.value = errorMessage(failure)
  } finally {
    submitting.value = false
  }
}

async function remove(row) {
  if (deleting.value !== null || !window.confirm('이 쿠폰을 삭제할까요?')) {
    return
  }
  deleting.value = row.id
  error.value = ''
  notice.value = ''
  try {
    await coupons.remove(row.id)
    await refresh()
  } catch (failure) {
    error.value = errorMessage(failure)
  } finally {
    deleting.value = null
  }
}

onBeforeUnmount(() => {
  if (preview.value) {
    URL.revokeObjectURL(preview.value)
  }
})
</script>
<template>
  <div class="host-page">
    <HostHeader
      :back="{ name: backName, params: { eventId } }"
      :title="locked ? '쿠폰 현황' : '쿠폰 등록'"
    />
    <main class="host-main coupons">
      <p v-if="problem" class="qk-error" role="alert">{{ problem }}</p>

      <section v-if="giveaway" class="qk-stage">
        <KokArt :prize="giveaway.prizeName" size="40%" motion="float" />
        <h2>{{ giveaway.prizeName }}</h2>
        <p>등록한 쿠폰</p>
        <strong>{{ rows.length }}장</strong> / 정원 {{ giveaway.capacity }}명
      </section>
      <div class="coupons__stats">
        <span class="coupons__stat coupons__stat--accent">
          <strong>{{ stock.availableCount }}</strong><span>배정 가능</span>
        </span>
        <span class="coupons__stat">
          <strong>{{ assignedCount }}</strong><span>배정됨</span>
        </span>
        <span class="coupons__stat">
          <strong>{{ earliest ?? '-' }}</strong><span>가장 빠른 만료</span>
        </span>
      </div>

      <p v-if="permissions.reason" class="qk-muted">{{ permissions.reason }}</p>
      <form
        v-if="!locked"
        class="qk-card coupons__form"
        @submit.prevent="register"
      >
        <div class="coupons__inputs">
          <label
            class="coupons__image"
            :class="{ 'coupons__image--filled': preview }"
          >
            <img v-if="preview" :src="preview" alt="고른 쿠폰 이미지" />
            <span v-else>이미지 선택</span>
            <input
              ref="fileInput"
              type="file"
              :accept="ACCEPT"
              class="sr-only"
              :disabled="locked"
              @change="pick"
            />
          </label>
          <div class="coupons__fields">
            <label for="coupon-code" class="sr-only">쿠폰 코드</label>
            <input
              id="coupon-code"
              v-model="code"
              class="host-input coupons__input"
              placeholder="쿠폰 코드 입력"
              autocomplete="off"
              :disabled="locked"
            />
            <label for="coupon-expiry" class="sr-only">유효기간</label>
            <input
              id="coupon-expiry"
              v-model="expiresOn"
              class="host-input coupons__input"
              type="date"
              :min="today"
              :disabled="locked"
              aria-describedby="coupon-expiry-hint"
            />
            <span id="coupon-expiry-hint" class="coupons__hint"
              >유효기간은 선택이에요</span
            >
          </div>
        </div>
        <button
          class="qk-btn qk-btn--ink qk-btn--block coupons__submit"
          type="submit"
          :disabled="!valid || submitting || locked"
        >
          {{ submitting ? '등록하는 중…' : '등록하기' }}
        </button>
        <span class="coupons__hint">
          이미지 한 장마다 코드를 하나씩 입력해요. 같은 코드는 다시 등록되지
          않아요.
        </span>
      </form>

      <p v-if="error" class="qk-error" role="alert">{{ error }}</p>
      <p v-if="notice" class="host-accent" role="status">{{ notice }}</p>

      <span class="coupons__count">등록된 쿠폰 {{ rows.length }}장</span>
      <ul class="coupons__list">
        <li v-for="row in rows" :key="row.id" class="coupons__row">
          <KokArt :prize="giveaway?.prizeName" :size="48" />
          <span class="coupons__row-body">
            <strong :class="{ 'host-accent': row.available }">{{
              row.label
            }}</strong>
            <span>{{ row.expiry }}</span>
          </span>
          <button
            v-if="row.deletable && permissions.canDelete"
            class="coupons__delete"
            :disabled="deleting !== null"
            @click="remove(row)"
          >
            삭제
          </button>
          <span v-else class="coupons__fixed">삭제 불가</span>
        </li>
      </ul>
    </main>
  </div>
</template>

<style scoped>
.coupons {
  gap: 12px;
}

.coupons__stats {
  display: grid;
  grid-template-columns: repeat(3, minmax(0, 1fr));
  gap: 8px;
}

.coupons__stat {
  background: var(--qk-surface);
  border-radius: var(--qk-radius);
  padding: 10px 12px;
  display: flex;
  flex-direction: column;
  gap: 2px;
}

.coupons__stat strong {
  font-size: 20px;
}

.coupons__stat span {
  font-size: 12px;
  color: var(--qk-text-muted);
}

.coupons__stat--accent {
  background: var(--qk-accent-tint);
}

.coupons__stat--accent strong {
  color: var(--qk-accent-text, var(--qk-accent));
}

.coupons__stat--accent span {
  color: var(--qk-text-sub);
}

.coupons__form {
  padding: 14px;
  display: flex;
  flex-direction: column;
  gap: 10px;
}

.coupons__inputs {
  display: flex;
  gap: 10px;
}

.coupons__image {
  width: 84px;
  height: 84px;
  flex-shrink: 0;
  border-radius: var(--qk-radius);
  background: var(--qk-surface-low);
  border: 1px dashed var(--qk-accent);
  display: flex;
  align-items: center;
  justify-content: center;
  overflow: hidden;
  font-size: 12px;
  color: var(--qk-accent-text, var(--qk-accent));
  cursor: pointer;
}

.coupons__image--filled {
  border-style: solid;
}

.coupons__image img {
  width: 100%;
  height: 100%;
  object-fit: contain;
}

.coupons__fields {
  flex-grow: 1;
  min-width: 0;
  display: flex;
  flex-direction: column;
  gap: 8px;
}

.coupons__input {
  height: 38px;
  padding: 0 10px;
  background: var(--qk-surface-low);
  font-size: 14px;
}

.coupons__submit {
  height: 44px;
  font-size: 15px;
}

.coupons__hint {
  font-size: 12px;
  color: var(--qk-text-muted);
  line-height: 1.5;
}

.coupons__hint.qk-error {
  color: var(--qk-danger);
}

.coupons__count {
  margin-top: 4px;
  font-size: 13px;
  font-weight: 600;
  color: var(--qk-text-sub);
}

.coupons__list {
  margin: 0;
  padding: 0;
  list-style: none;
  display: flex;
  flex-direction: column;
}

.coupons__row {
  display: flex;
  align-items: center;
  gap: 10px;
  padding: 12px 4px;
  border-bottom: 1px solid var(--qk-divider, #1b1c1f);
}

.coupons__row-body {
  flex-grow: 1;
  min-width: 0;
  display: flex;
  flex-direction: column;
  gap: 2px;
}

.coupons__row-body strong {
  font-size: 14px;
  font-weight: 600;
  color: var(--qk-text-sub);
}

.coupons__row-body span {
  font-size: 12px;
  color: var(--qk-text-muted);
}

.coupons__delete {
  height: 32px;
  padding: 0 12px;
  background: none;
  color: var(--qk-danger);
  border: 1px solid var(--qk-danger-line, #5c2b2e);
  border-radius: 4px;
  font: inherit;
  font-size: 13px;
  cursor: pointer;
}

.coupons__fixed {
  font-size: 12px;
  color: var(--qk-text-muted);
}

.qk-stage {
  flex: none;
  border-radius: 24px;
  padding: 20px;
  font-weight: 650;
}
.qk-stage .kok {
  float: right;
  margin-right: -10px;
}
.qk-stage p {
  font-size: 14px;
  margin: 16px 0 2px;
}
.qk-stage strong {
  font-weight: 850;
  font-size: 34px;
  letter-spacing: -0.05em;
}
.coupons__image:focus-within {
  outline: 3px solid #5378ff;
}
</style>
