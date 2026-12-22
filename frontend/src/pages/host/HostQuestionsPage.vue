<script setup>
import { computed, ref } from 'vue'

import AnswerDraftPanel from '../../components/host/AnswerDraftPanel.vue'
import HostHeader from '../../components/host/HostHeader.vue'
import { hostApi } from '../../host/api.js'
import { errorMessage, useHostEvent } from '../../host/event.js'
import { useLiveRefresh } from '../../host/live.js'
import {
  QUESTION_FILTERS,
  formatTime,
  questionCounts,
  sortQuestionGroups,
  unassignedGroups,
} from '../../host/model.js'

// C18 질문 목록(QA-05·07·08·09·10)
const props = defineProps({ eventId: { type: String, required: true } })

const { problem, load: loadEvent, live } = useHostEvent(props.eventId)
const filter = ref('ALL')
const groups = ref([])
const unassigned = ref([])
const loaded = ref(false)
const error = ref('')
const busyGroup = ref(null)
// AI 답변 초안 패널을 펼친 묶음(F1310). 한 번에 하나만 연다
const draftGroup = ref(null)
// 묶이지 않은 채팅 중 원문을 펼쳐 볼 단계(QA-07·08, 읽기 전용)
const openStage = ref(null)

const counts = computed(() => questionCounts(groups.value))
const openGroup = computed(
  () => unassigned.value.find((item) => item.stage === openStage.value) ?? null,
)
const visibleGroups = computed(() => {
  const statuses = QUESTION_FILTERS.find(
    (item) => item.key === filter.value,
  ).statuses
  return sortQuestionGroups(
    groups.value.filter((group) => statuses.includes(group.status)),
  )
})

async function load() {
  await loadEvent()
  if (problem.value) {
    return
  }
  try {
    const [all, unverified, ungrouped] = await Promise.all([
      hostApi.findQuestionGroups(props.eventId, QUESTION_FILTERS[0].statuses),
      hostApi.findUnverifiedQuestions(props.eventId),
      hostApi.findUngroupedQuestions(props.eventId),
    ])
    groups.value = all
    unassigned.value = unassignedGroups([...unverified, ...ungrouped])
    loaded.value = true
  } catch (failure) {
    error.value = errorMessage(failure)
  }
}

const { refresh } = useLiveRefresh(load)

function filterLabel(item) {
  return item.key === 'ALL'
    ? item.label
    : `${item.label} ${counts.value[item.key]}`
}

async function answer(group) {
  if (busyGroup.value !== null) {
    return
  }
  busyGroup.value = group.groupId
  error.value = ''
  try {
    if (group.status === 'ANSWERING') {
      await hostApi.endAnswer(group.groupId)
    } else {
      await hostApi.startAnswer(group.groupId)
    }
    await refresh()
  } catch (failure) {
    error.value = errorMessage(failure)
  } finally {
    busyGroup.value = null
  }
}
</script>

<template>
  <div class="host-page">
    <HostHeader
      :back="{ name: 'host-event', params: { eventId } }"
      title="질문 목록"
      :bordered="false"
    />
    <nav class="questions__filters" aria-label="질문 상태">
      <button
        v-for="item in QUESTION_FILTERS"
        :key="item.key"
        class="host-pill"
        :class="{ 'host-pill--on': filter === item.key }"
        :aria-pressed="filter === item.key"
        @click="filter = item.key"
      >
        {{ filterLabel(item) }}
      </button>
    </nav>

    <main class="host-main questions__list">
      <p v-if="problem" class="qk-error" role="alert">{{ problem }}</p>
      <p v-if="error" class="qk-error" role="alert">{{ error }}</p>
      <p
        v-if="loaded && visibleGroups.length === 0"
        class="qk-muted questions__empty"
      >
        아직 이 상태의 질문이 없어요
      </p>
      <article
        v-for="group in visibleGroups"
        :key="group.groupId"
        class="qk-card questions__card"
        :class="{ 'questions__card--answering': group.status === 'ANSWERING' }"
      >
        <div class="questions__meta">
          <span
            v-if="group.status === 'ANSWERING'"
            class="host-tag host-tag--solid"
            >답변 중</span
          >
          <span v-else-if="group.status === 'OPEN'" class="host-tag">대기</span>
          <span v-else class="host-tag host-tag--muted">완료</span>
          <span
            class="questions__askers"
            :class="{ 'host-accent': group.status === 'ANSWERING' }"
          >
            {{ group.askerCount }}명
          </span>
        </div>
        <span class="questions__text">{{ group.representativeText }}</span>
        <button
          v-if="group.status === 'ANSWERING'"
          class="qk-btn qk-btn--block questions__action"
          :disabled="busyGroup !== null || !live"
          @click="answer(group)"
        >
          답변 완료
        </button>
        <button
          v-else-if="group.status === 'OPEN'"
          class="qk-btn qk-btn--secondary qk-btn--block questions__action"
          :disabled="busyGroup !== null || !live"
          @click="answer(group)"
        >
          답변 시작
        </button>
        <template v-if="group.status !== 'ANSWERED'">
          <button
            type="button"
            class="questions__draft-toggle"
            :aria-expanded="draftGroup === group.groupId"
            @click="
              draftGroup = draftGroup === group.groupId ? null : group.groupId
            "
          >
            {{ draftGroup === group.groupId ? 'AI 초안 닫기' : 'AI 답변 초안' }}
          </button>
          <AnswerDraftPanel
            v-if="draftGroup === group.groupId"
            :group-id="group.groupId"
            :disabled="!live"
          />
        </template>
      </article>
    </main>

    <section class="questions__unassigned" aria-label="아직 묶이지 않은 채팅">
      <span class="questions__unassigned-title"
        >아직 묶이지 않은 채팅
        <span class="questions__unassigned-hint">눌러서 원문 보기</span></span
      >
      <div class="questions__grid">
        <button
          v-for="item in unassigned"
          :key="item.stage"
          type="button"
          class="questions__stat"
          :class="{ 'questions__stat--open': openStage === item.stage }"
          :aria-expanded="openStage === item.stage"
          aria-controls="unassigned-items"
          @click="openStage = openStage === item.stage ? null : item.stage"
        >
          <strong>{{ item.count }}</strong>
          <span>{{ item.label }}</span>
        </button>
      </div>
      <ul
        v-if="openGroup"
        id="unassigned-items"
        class="questions__raw"
        :aria-label="`${openGroup.label} 질문`"
      >
        <li v-if="openGroup.items.length === 0" class="qk-muted">
          이 단계의 질문이 없어요
        </li>
        <li v-for="item in openGroup.items" :key="item.questionId">
          <span class="questions__raw-time">{{
            formatTime(item.askedAt)
          }}</span>
          <span class="questions__raw-text">{{ item.text }}</span>
        </li>
      </ul>
    </section>
  </div>
</template>

<style scoped>
.questions__filters {
  flex-shrink: 0;
  display: flex;
  gap: 6px;
  padding: 4px 16px 12px;
  border-bottom: 1px solid var(--qk-surface);
  overflow-x: auto;
}

.questions__list {
  gap: 10px;
  padding: 12px 16px;
  overflow-y: auto;
}

.questions__empty {
  margin: 24px 0;
  text-align: center;
  font-size: 14px;
}

.questions__card {
  display: flex;
  flex-direction: column;
  gap: 10px;
  border: 1px solid transparent;
}

.questions__card--answering {
  border-color: var(--qk-accent-text, var(--qk-accent));
}

.questions__meta {
  display: flex;
  align-items: center;
  justify-content: space-between;
}

.questions__askers {
  font-size: 13px;
  font-weight: 700;
  font-variant-numeric: tabular-nums;
}

.questions__text {
  font-size: 16px;
  font-weight: 600;
  line-height: 1.4;
  overflow-wrap: anywhere;
}

.questions__action {
  height: 42px;
  font-size: 15px;
}

.questions__draft-toggle {
  align-self: flex-start;
  padding: 4px 0;
  border: 0;
  background: none;
  color: var(--qk-accent-text);
  font: inherit;
  font-size: 14px;
  font-weight: 600;
  cursor: pointer;
}

.questions__unassigned {
  flex-shrink: 0;
  padding: 12px 16px 16px;
  background: var(--qk-surface-low);
  display: flex;
  flex-direction: column;
  gap: 8px;
}

.questions__unassigned-title {
  font-size: 13px;
  font-weight: 600;
  color: var(--qk-text-sub);
}

.questions__grid {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: 8px;
}

.questions__unassigned-hint {
  margin-left: 6px;
  font-weight: 400;
  color: var(--qk-text-muted);
}

.questions__stat {
  background: var(--qk-surface);
  border: 1px solid transparent;
  border-radius: var(--qk-radius);
  padding: 10px 12px;
  display: flex;
  flex-direction: column;
  align-items: flex-start;
  gap: 2px;
  color: var(--qk-text);
  font: inherit;
  text-align: left;
  cursor: pointer;
}

.questions__stat--open {
  border-color: var(--qk-accent-text, var(--qk-accent));
}

.questions__raw {
  margin: 0;
  padding: 0;
  list-style: none;
  max-height: 30vh;
  overflow-y: auto;
  display: flex;
  flex-direction: column;
  gap: 6px;
  font-size: 14px;
}

.questions__raw li {
  display: flex;
  gap: 8px;
  padding: 8px 10px;
  border-radius: var(--qk-radius);
  background: var(--qk-surface);
  line-height: 1.4;
}

.questions__raw-time {
  flex-shrink: 0;
  color: var(--qk-text-muted);
  font-variant-numeric: tabular-nums;
}

.questions__raw-text {
  overflow-wrap: anywhere;
}

.questions__stat strong {
  font-size: 18px;
}

.questions__stat span {
  font-size: 12px;
  color: var(--qk-text-muted);
}
</style>
