// 다크·라이트 테마(참여자·호스트 공통)의 규칙. 선택 상태는 stores/theme.js(Pinia)에 있다.
// 색 값은 styles/theme.css의 토큰에 있고, 여기서는 <html data-theme>만 바꾼다.
// index.html의 인라인 스크립트가 첫 화면 전에 같은 규칙으로 data-theme을 적용한다(깜빡임 방지).
export const THEME_KEY = 'qkok.theme'
export const PREFERENCES = ['system', 'light', 'dark']
export const THEME_COLORS = { dark: '#0e1011', light: '#f6f7f9' }
export const LIGHT_QUERY = '(prefers-color-scheme: light)'

export function resolveMode(preference, systemPrefersLight) {
  if (preference === 'light' || preference === 'dark') {
    return preference
  }
  return systemPrefersLight ? 'light' : 'dark'
}

/** 고른 값을 <html>과 브라우저 상단 색에 적용한다. */
export function applyTheme(root, preference, mode) {
  if (preference === 'system') {
    delete root.dataset.theme
  } else {
    root.dataset.theme = preference
  }
  root.ownerDocument
    ?.querySelector('meta[name="theme-color"]')
    ?.setAttribute('content', THEME_COLORS[mode])
}

export function readPreference(store) {
  try {
    const saved = store?.getItem(THEME_KEY)
    return saved === 'light' || saved === 'dark' ? saved : 'system'
  } catch {
    return 'system'
  }
}

/** 'system'이면 저장한 선택을 지우고 기기 설정을 따른다. 저장소가 막혀 있으면 이번 방문에만 적용한다. */
export function savePreference(store, preference) {
  try {
    if (preference === 'system') {
      store?.removeItem(THEME_KEY)
    } else {
      store?.setItem(THEME_KEY, preference)
    }
  } catch {
    // 저장소가 막혀 있으면 이번 방문에만 적용한다.
  }
}

export function themeStorage() {
  try {
    return globalThis.localStorage ?? null
  } catch {
    return null
  }
}
