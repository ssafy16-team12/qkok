<script setup>
import { computed, ref } from 'vue'
import { useRouter } from 'vue-router'

import {
  NICKNAME_MAX,
  NICKNAME_MIN,
  unconfirmedWithdrawalRoute,
  validNickname,
} from '../auth/session.js'
import PageHeader from '../components/PageHeader.vue'
import PushBanner from '../components/PushBanner.vue'
import ThemeToggle from '../components/ThemeToggle.vue'
import { useSessionStore } from '../stores/session.js'

// 마이페이지(C12): 내 정보와 닉네임 수정(AUTH-09), 기기 알림 켜기(NOTI-01), 화면 테마,
// 로그아웃(AUTH-03), 회원 탈퇴.
const PROVIDERS = { google: 'Google' }

const router = useRouter()
const session = useSessionStore()
const error = ref('')
const busy = ref(false)
const editing = ref(false)
const draft = ref('')
const confirmingWithdrawal = ref(false)

const provider = computed(
  () => PROVIDERS[session.user?.provider] ?? session.user?.provider ?? '',
)
const draftValid = computed(() => validNickname(draft.value))

function startEdit() {
  draft.value = session.user?.nickname ?? ''
  error.value = ''
  editing.value = true
}

function cancelEdit() {
  editing.value = false
  error.value = ''
}

async function run(action) {
  busy.value = true
  error.value = ''
  try {
    await action()
  } catch (failure) {
    error.value = failure.message
  } finally {
    busy.value = false
  }
}

function saveNickname() {
  if (!draftValid.value) {
    return
  }
  return run(async () => {
    await session.updateNickname(draft.value)
    editing.value = false
  })
}

function onLogout() {
  return run(async () => {
    await session.logout()
    router.replace({ name: 'login' })
  })
}

async function onWithdraw() {
  busy.value = true
  error.value = ''
  try {
    await session.withdraw()
    router.replace({ name: 'login' })
  } catch (failure) {
    const unconfirmed = unconfirmedWithdrawalRoute(failure)
    if (unconfirmed) {
      router.replace(unconfirmed)
      return
    }
    error.value = failure.message
  } finally {
    busy.value = false
  }
}
</script>

<template>
  <div class="me">
    <PageHeader title="내 정보" back="/" />
    <main class="me__main">
      <div class="me__profile">
        <span class="me__avatar">{{
          session.user?.nickname?.slice(0, 1)
        }}</span>
        <div v-if="!editing" class="me__identity">
          <strong>{{ session.user?.nickname }}</strong>
          <p class="qk-muted">{{ provider }} 계정으로 로그인</p>
        </div>
        <button
          v-if="!editing"
          class="me__edit"
          type="button"
          :disabled="busy"
          @click="startEdit"
        >
          닉네임 수정
        </button>
        <form v-else class="me__form" @submit.prevent="saveNickname">
          <label for="nickname" class="me__label">닉네임</label>
          <input
            id="nickname"
            v-model="draft"
            class="me__input"
            autocomplete="nickname"
            :maxlength="NICKNAME_MAX * 2"
          />
          <p class="qk-muted me__hint">
            {{ NICKNAME_MIN }}~{{ NICKNAME_MAX }}자로 입력해 주세요
          </p>
          <div class="me__actions">
            <button
              class="qk-btn qk-btn--secondary"
              type="button"
              :disabled="busy"
              @click="cancelEdit"
            >
              취소
            </button>
            <button class="qk-btn" :disabled="busy || !draftValid">저장</button>
          </div>
        </form>
      </div>
      <PushBanner class="me__push" />
      <div class="me__row">
        <span>화면 테마</span>
        <ThemeToggle />
      </div>
      <div class="me__spacer" />
      <p v-if="error" class="qk-error" role="alert">{{ error }}</p>
      <section
        v-if="confirmingWithdrawal"
        class="qk-card me__withdraw"
        aria-labelledby="withdraw-title"
      >
        <strong id="withdraw-title">정말 탈퇴할까요?</strong>
        <p class="qk-muted">
          닉네임과 로그인 정보가 지워지고 이 계정으로 다시 들어올 수 없어요.
          참여한 행사의 채팅과 당첨 기록은 "탈퇴한 사용자"로 남아요. 받은
          기프티콘도 더는 볼 수 없어요.
        </p>
        <div class="me__actions">
          <button
            class="qk-btn qk-btn--secondary"
            type="button"
            :disabled="busy"
            @click="confirmingWithdrawal = false"
          >
            취소
          </button>
          <button
            class="qk-btn me__danger"
            type="button"
            :disabled="busy"
            @click="onWithdraw"
          >
            탈퇴하기
          </button>
        </div>
      </section>
      <button
        class="qk-btn qk-btn--secondary qk-btn--block"
        :disabled="busy"
        @click="onLogout"
      >
        로그아웃
      </button>
      <p class="qk-muted me__note">로그아웃하면 이 기기의 채팅 연결이 끊겨요</p>
      <button
        v-if="!confirmingWithdrawal"
        class="me__link"
        type="button"
        :disabled="busy"
        @click="confirmingWithdrawal = true"
      >
        회원 탈퇴
      </button>
    </main>
  </div>
</template>

<style scoped>
.me {
  flex-grow: 1;
  display: flex;
  flex-direction: column;
}

.me__main {
  flex-grow: 1;
  display: flex;
  flex-direction: column;
  gap: 12px;
  padding: 20px 16px 24px;
}

.me__profile {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 14px;
  padding: 4px 4px 12px;
}

.me__identity {
  flex: 1 1 0;
  min-width: 0;
}

.me__profile strong {
  font-size: 19px;
  overflow-wrap: anywhere;
}

.me__profile p {
  margin: 3px 0 0;
  font-size: 13px;
}

.me__avatar {
  width: 56px;
  height: 56px;
  flex-shrink: 0;
  display: flex;
  align-items: center;
  justify-content: center;
  border-radius: 50%;
  background: var(--qk-secondary-bg);
  color: var(--qk-text-sub);
  font-size: 20px;
  font-weight: 700;
}

.me__edit,
.me__link {
  padding: 6px 4px;
  border: 0;
  background: none;
  color: var(--qk-text-muted);
  font: inherit;
  font-size: 14px;
  text-decoration: underline;
  cursor: pointer;
}

.me__form {
  flex: 1 1 100%;
  display: flex;
  flex-direction: column;
  gap: 8px;
}

.me__label {
  font-size: 14px;
  font-weight: 600;
}

.me__input {
  height: 48px;
  padding: 0 14px;
  border: 1px solid var(--qk-accent-text);
  border-radius: var(--qk-radius);
  background: var(--qk-surface);
  color: var(--qk-text);
  font: inherit;
  font-size: 16px;
}

.me__hint {
  margin: 0;
  font-size: 13px;
}

.me__actions {
  display: grid;
  grid-template-columns: 1fr 1fr;
  gap: 8px;
}

.me__push {
  margin: 0;
}

.me__row {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  padding: 12px 16px;
  border-radius: var(--qk-radius);
  background: var(--qk-surface);
  font-size: 15px;
  font-weight: 600;
}

.me__spacer {
  flex-grow: 1;
}

.me__note {
  margin: 0;
  font-size: 13px;
  text-align: center;
}

.me__link {
  align-self: center;
}

.me__withdraw {
  display: flex;
  flex-direction: column;
  gap: 10px;
}

.me__withdraw p {
  margin: 0;
  font-size: 14px;
  line-height: 1.5;
}

.me__danger {
  border: 1px solid var(--qk-danger-line);
  background: var(--qk-surface);
  color: var(--qk-danger);
}
</style>
