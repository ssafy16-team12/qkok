// 다크·라이트 테마(참여자·호스트 공통). 기본은 기기 설정을 따르고, 사용자가 고르면 이 브라우저에 기억한다.
// 색 값은 styles/theme.css의 토큰에 있고, 여기서는 <html data-theme>만 바꾼다.
// index.html의 인라인 스크립트가 첫 화면 전에 같은 규칙으로 data-theme을 적용한다(깜빡임 방지).
import { reactive } from 'vue'

export const THEME_KEY = 'qkok.theme'
export const PREFERENCES = ['system', 'light', 'dark']
export const THEME_COLORS = { dark: '#0e1011', light: '#f6f7f9' }

const LIGHT_QUERY = '(prefers-color-scheme: light)'

export const theme = reactive({ preference: 'system', mode: 'dark' })

let media = null

/** 저장된 선택을 읽어 적용하고, 기기 설정이 바뀌면 따라간다. 앱 시작 때 한 번 부른다. */
export function initTheme({
  store = storage(),
  root = document.documentElement,
  matchMedia = globalThis.matchMedia,
} = {}) {
  media = matchMedia?.(LIGHT_QUERY) ?? null
  media?.addEventListener?.('change', () => apply(root))
  theme.preference = readPreference(store)
  apply(root)
}

/** 'system'이면 저장한 선택을 지우고 기기 설정을 따른다. */
export function setThemePreference(
  preference,
  { store = storage(), root = document.documentElement } = {},
) {
  if (!PREFERENCES.includes(preference)) {
    return
  }
  theme.preference = preference
  try {
    if (preference === 'system') {
      store?.removeItem(THEME_KEY)
    } else {
      store?.setItem(THEME_KEY, preference)
    }
  } catch {
    // 저장소가 막혀 있으면 이번 방문에만 적용한다.
  }
  apply(root)
}

export function resolveMode(preference, systemPrefersLight) {
  if (preference === 'light' || preference === 'dark') {
    return preference
  }
  return systemPrefersLight ? 'light' : 'dark'
}

function apply(root) {
  theme.mode = resolveMode(theme.preference, media?.matches ?? false)
  if (theme.preference === 'system') {
    delete root.dataset.theme
  } else {
    root.dataset.theme = theme.preference
  }
  root.ownerDocument
    ?.querySelector('meta[name="theme-color"]')
    ?.setAttribute('content', THEME_COLORS[theme.mode])
}

function readPreference(store) {
  try {
    const saved = store?.getItem(THEME_KEY)
    return saved === 'light' || saved === 'dark' ? saved : 'system'
  } catch {
    return 'system'
  }
}

function storage() {
  try {
    return globalThis.localStorage ?? null
  } catch {
    return null
  }
}
