<script setup>
import { computed, ref } from 'vue'
import { useRouter } from 'vue-router'

import {
  NICKNAME_MAX,
  NICKNAME_MIN,
  unconfirmedWithdrawalRoute,
  validNickname,
} from '../auth/session.js'
import ActionSheet from '../components/ActionSheet.vue'
import BottomNav from '../components/BottomNav.vue'
import KokArt from '../components/KokArt.vue'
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

function askWithdrawal() {
  error.value = ''
  confirmingWithdrawal.value = true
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
  <div class="qk-screen">
    <div class="qk-stage">
      <PageHeader title="내 정보" back="/" />
      <KokArt name="kok" motion="float" size="46%" />
      <div class="profile">
        <h1>{{ session.user?.nickname }}</h1>
        <p>{{ provider }} 계정으로 로그인</p>
        <button class="qk-btn qk-btn--ink" :disabled="busy" @click="startEdit">
          닉네임 수정
        </button>
      </div>
    </div>
    <main class="qk-sheet">
      <RouterLink to="/me/events" class="qk-row"
        ><KokArt name="ticket" />참여한 행사</RouterLink
      >
      <RouterLink to="/me/wins" class="qk-row"><KokArt />당첨함</RouterLink>
      <RouterLink to="/notifications" class="qk-row"
        ><KokArt name="bell" />알림</RouterLink
      >
      <ActionSheet
        v-if="editing"
        :busy="busy"
        aria-label="닉네임 수정"
        @dismiss="cancelEdit"
      >
        <KokArt name="neutral" :size="84" />
        <form class="me__form" @submit.prevent="saveNickname">
          <p v-if="error" class="qk-error" role="alert">{{ error }}</p>
          <label for="nickname" class="me__label">닉네임</label>
          <input
            id="nickname"
            v-model="draft"
            autofocus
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
        </form></ActionSheet
      >
      <PushBanner class="me__push" />
      <div class="me__row">
        <span>화면 테마</span>
        <ThemeToggle />
      </div>
      <div class="me__spacer" />
      <p
        v-if="error && !editing && !confirmingWithdrawal"
        class="qk-error"
        role="alert"
      >
        {{ error }}
      </p>
      <ActionSheet
        v-if="confirmingWithdrawal"
        :busy="busy"
        class="me__withdraw"
        aria-labelledby="withdraw-title"
        @dismiss="confirmingWithdrawal = false"
      >
        <KokArt name="goodbye" :size="96" />
        <p v-if="error" class="qk-error" role="alert">{{ error }}</p>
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
      </ActionSheet>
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
        @click="askWithdrawal"
      >
        회원 탈퇴
      </button>
    </main>
    <BottomNav />
  </div>
</template>
<style scoped>
.qk-stage {
  min-height: 276px;
  padding-bottom: 44px;
}
.qk-stage .kok {
  position: absolute;
  right: -2%;
  bottom: 10px;
}
.profile {
  position: relative;
  padding: 12px 0 0 22px;
  width: 60%;
}
h1 {
  font-size: 44px;
}
.profile p {
  font-size: 14px;
  margin: 8px 0 18px;
}
.profile button {
  min-height: 42px;
  font-size: 14px;
}
main {
  flex: 1;
  padding-top: 8px;
}
.me__row,
.me__actions {
  display: flex;
  gap: 10px;
  align-items: center;
  justify-content: space-between;
  margin: 18px 0;
  font-weight: 700;
  flex-wrap: wrap;
}
.me__actions {
  margin-bottom: 0;
}
.me__actions button {
  flex: 1;
}
.me__danger {
  background: var(--qk-danger);
  color: var(--qk-surface);
}
.me__note {
  text-align: center;
  margin: 10px 0 0;
  font-size: 13px;
}
.me__link {
  background: none;
  border: none;
  font-size: 14px;
  color: var(--qk-text-muted);
  margin: auto;
  display: block;
  min-height: 44px;
}
.me__label,
.me__withdraw strong {
  display: block;
  font-weight: 750;
  font-size: 24px;
  margin: 12px 0;
}
.me__input {
  padding: 16px;
  width: 100%;
  border: none;
  background: var(--qk-secondary-bg);
  border-radius: 16px;
  font-size: 18px;
  margin-bottom: 8px;
}
</style>
