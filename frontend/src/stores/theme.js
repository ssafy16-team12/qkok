// 화면 테마 선택. 기본은 기기 설정을 따르고, 사용자가 고르면 이 브라우저에 기억한다.
import { defineStore } from 'pinia'
import { ref } from 'vue'

import {
  LIGHT_QUERY,
  PREFERENCES,
  applyTheme,
  readPreference,
  resolveMode,
  savePreference,
  themeStorage,
} from '../theme/theme.js'

export const useThemeStore = defineStore('theme', () => {
  const preference = ref('system')
  const mode = ref('dark')
  let media = null

  /** 저장된 선택을 읽어 적용하고, 기기 설정이 바뀌면 따라간다. 앱 시작 때 한 번 부른다. */
  function init({
    store = themeStorage(),
    root = document.documentElement,
    matchMedia = globalThis.matchMedia,
  } = {}) {
    media = matchMedia?.(LIGHT_QUERY) ?? null
    media?.addEventListener?.('change', () => apply(root))
    preference.value = readPreference(store)
    apply(root)
  }

  function choose(
    next,
    { store = themeStorage(), root = document.documentElement } = {},
  ) {
    if (!PREFERENCES.includes(next)) {
      return
    }
    preference.value = next
    savePreference(store, next)
    apply(root)
  }

  function apply(root) {
    mode.value = resolveMode(preference.value, media?.matches ?? false)
    applyTheme(root, preference.value, mode.value)
  }

  return { preference, mode, init, choose }
})
