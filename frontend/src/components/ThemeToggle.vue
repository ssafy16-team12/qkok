<script setup>
import { useThemeStore } from '../stores/theme.js'
import { PREFERENCES } from '../theme/theme.js'

// 테마 선택(시스템·라이트·다크). 마이페이지 등 설정 화면에 둔다.
const LABELS = { system: '시스템', light: '라이트', dark: '다크' }
const theme = useThemeStore()
</script>

<template>
  <div class="theme-toggle" role="radiogroup" aria-label="화면 테마">
    <button
      v-for="preference in PREFERENCES"
      :key="preference"
      type="button"
      role="radio"
      class="theme-toggle__option"
      :class="{ 'theme-toggle__option--on': theme.preference === preference }"
      :aria-checked="theme.preference === preference"
      @click="theme.choose(preference)"
    >
      {{ LABELS[preference] }}
    </button>
  </div>
</template>

<style scoped>
.theme-toggle {
  display: inline-flex;
  gap: 4px;
  padding: 4px;
  border-radius: 24px;
  background: var(--qk-surface);
}

.theme-toggle__option {
  height: 32px;
  padding: 0 14px;
  border: 0;
  border-radius: 24px;
  background: none;
  color: var(--qk-text-sub);
  font: inherit;
  font-size: 14px;
  cursor: pointer;
}

.theme-toggle__option--on {
  background: var(--qk-accent);
  color: var(--qk-on-accent);
  font-weight: 600;
}
</style>
