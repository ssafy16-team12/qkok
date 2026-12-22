<script setup>
import { computed, onMounted, onUnmounted, ref } from 'vue'
import { useRoute } from 'vue-router'

import BottomNav from '../components/BottomNav.vue'
import KokScene from '../components/KokScene.vue'
import PageHeader from '../components/PageHeader.vue'
import { startPolling } from '../participant/polling.js'
import { useMyQuestionsStore } from '../stores/myQuestions.js'

// 내 질문(C7, QA-11): 내가 쓴 질문과 묶음의 답변 상태.
const route = useRoute()
const id = Number(route.params.eventId)
const myQuestions = useMyQuestionsStore()
const questions = computed(() => myQuestions.byEvent[id] ?? null)
const error = ref('')

const STATUS = {
  ANSWERING: { label: '답변 중', tone: 'on' },
  OPEN: { label: '답변 대기', tone: 'line' },
  ANSWERED: { label: '답변 완료', tone: 'done' },
}
const GROUPING = { label: '묶는 중', tone: 'wait' }

// 묶기는 비동기이고 답변 상태는 호스트가 바꾸니, 열려 있는 동안 10초마다 다시 읽는다(QA-11).
const REFRESH_MS = 10000
let disposed = false
let stopPolling = () => {}

async function load() {
  try {
    await myQuestions.load(id)
    if (!disposed) {
      error.value = ''
    }
  } catch (failure) {
    if (!disposed) {
      error.value = failure.message
    }
  }
}

onMounted(() => {
  stopPolling = startPolling(load, REFRESH_MS)
})
onUnmounted(() => {
  disposed = true
  stopPolling()
})

function state(question) {
  return question.groupId === null
    ? GROUPING
    : (STATUS[question.groupStatus] ?? GROUPING)
}

function timeText(value) {
  return new Date(value).toLocaleTimeString('ko-KR', {
    hour: '2-digit',
    minute: '2-digit',
  })
}

const ordered = computed(() => {
  const list = questions.value ?? []
  const answering = list.find((q) => q.groupStatus === 'ANSWERING')
  return answering ? [answering, ...list.filter((q) => q !== answering)] : list
})
</script>
<template>
  <div class="qk-screen">
    <PageHeader title="내 질문" :back="`/events/${id}`" />
    <main class="qk-stack">
      <p class="qk-muted questions__intro">
        채팅 중 질문으로 보이는 말은 비슷한 질문끼리 묶여 호스트에게 전달돼요
      </p>
      <p v-if="error" class="qk-error" role="alert">{{ error }}</p>
      <p
        v-if="questions && questions.length === 0"
        class="qk-muted questions__empty"
      >
        <KokScene scene="question" /><br />아직 질문으로 전달된 채팅이 없어요.
      </p>
      <section
        v-for="(question, index) in ordered"
        :key="question.questionId"
        :class="{ 'qk-stage': index === 0 }"
      >
        <article
          class="qk-card questions__card"
          :class="`questions__card--${state(question).tone}`"
        >
          <div class="questions__top">
            <span class="questions__status">{{ state(question).label }}</span>
            <span class="qk-muted questions__time">{{
              timeText(question.askedAt)
            }}</span>
          </div>
          <strong>{{ question.text }}</strong>
          <span
            v-if="
              question.representativeText &&
              question.representativeText !== question.text
            "
            class="qk-muted questions__rep"
          >
            대표 질문: {{ question.representativeText }}
          </span>
        </article>
        <KokScene v-if="index === 0" scene="question" />
      </section>
    </main>
    <BottomNav group="room" />
  </div>
</template>
<style scoped>
.questions__intro {
  margin: 0 0 4px;
  font-size: 13px;
  line-height: 1.5;
}

.questions__empty {
  padding: 40px 0;
  text-align: center;
}

.questions__card {
  display: flex;
  flex-direction: column;
  gap: 8px;
}

.questions__card strong {
  font-size: 16px;
  font-weight: 600;
  line-height: 1.4;
}

.questions__top {
  display: flex;
  align-items: center;
  justify-content: space-between;
}

.questions__status {
  padding: 1px 10px;
  border: 1px solid var(--qk-line);
  border-radius: 24px;
  color: var(--qk-text-muted);
  font-size: 12px;
  font-weight: 600;
}

.questions__card--on {
  border: 1px solid var(--qk-accent-tint);
}

.questions__card--on .questions__status {
  border-color: var(--qk-accent-text);
  background: var(--qk-accent);
  color: var(--qk-on-accent);
}

.questions__card--line .questions__status {
  border-color: var(--qk-accent-text);
  color: var(--qk-accent-text);
}

.questions__card--done,
.questions__card--wait {
  background: var(--qk-surface-low);
}

.questions__card--done strong {
  color: var(--qk-text-muted);
}

.questions__time,
.questions__rep {
  font-size: 12px;
}

.scene {
  aspect-ratio: 390/180;
}
.qk-stage {
  border-radius: 26px;
  padding: 16px 0 0;
}
.qk-stage article {
  background: white;
  color: var(--qk-ink);
  margin: 0 16px 8px;
  border: none;
  border-bottom-left-radius: 4px;
  --qk-text-muted: #555e57;
  --qk-accent-text: #116532;
}
.qk-stage strong {
  font-weight: 780;
  font-size: 24px;
  line-height: 1.27;
  color: inherit;
}
.questions__status {
  padding: 5px 10px;
  font-size: 14px;
}
</style>
