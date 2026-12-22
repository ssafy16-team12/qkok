import { readFileSync } from 'node:fs'

import { createPinia, setActivePinia } from 'pinia'
import { beforeEach, expect, test } from 'vitest'

import { useThemeStore } from '../stores/theme.js'
import { THEME_COLORS, THEME_KEY, resolveMode } from './theme.js'

let theme

beforeEach(() => {
  setActivePinia(createPinia())
  theme = useThemeStore()
})

function memoryStore(initial = {}) {
  const values = new Map(Object.entries(initial))
  return {
    getItem: (key) => values.get(key) ?? null,
    setItem: (key, value) => values.set(key, value),
    removeItem: (key) => values.delete(key),
    values,
  }
}

function fakeRoot() {
  const meta = {
    content: '',
    setAttribute: (_, value) => (meta.content = value),
  }
  return {
    dataset: {},
    meta,
    ownerDocument: { querySelector: () => meta },
  }
}

function fakeMedia(matches) {
  const listeners = []
  const media = {
    matches,
    addEventListener: (_, listener) => listeners.push(listener),
    change(next) {
      media.matches = next
      listeners.forEach((listener) => listener())
    },
  }
  return media
}

test('고른 값이 없으면 기기 설정을 따르고 data-theme을 두지 않는다', () => {
  const root = fakeRoot()
  const media = fakeMedia(true)

  theme.init({ store: memoryStore(), root, matchMedia: () => media })

  expect(theme.preference).toBe('system')
  expect(theme.mode).toBe('light')
  expect(root.dataset.theme).toBeUndefined()
  expect(root.meta.content).toBe(THEME_COLORS.light)

  media.change(false)
  expect(theme.mode).toBe('dark')
  expect(root.meta.content).toBe(THEME_COLORS.dark)
})

test('저장한 선택이 기기 설정보다 우선한다', () => {
  const root = fakeRoot()

  theme.init({
    store: memoryStore({ [THEME_KEY]: 'dark' }),
    root,
    matchMedia: () => fakeMedia(true),
  })

  expect(theme.mode).toBe('dark')
  expect(root.dataset.theme).toBe('dark')
})

test('고르면 기억하고, 시스템을 고르면 기억을 지운다', () => {
  const root = fakeRoot()
  const store = memoryStore()
  theme.init({ store, root, matchMedia: () => fakeMedia(false) })

  theme.choose('light', { store, root })
  expect(store.values.get(THEME_KEY)).toBe('light')
  expect(root.dataset.theme).toBe('light')
  expect(theme.mode).toBe('light')

  theme.choose('system', { store, root })
  expect(store.values.has(THEME_KEY)).toBe(false)
  expect(root.dataset.theme).toBeUndefined()
  expect(theme.mode).toBe('dark')
})

test('저장소가 막혀 있거나 값이 잘못돼도 기기 설정으로 동작한다', () => {
  const root = fakeRoot()
  const blocked = {
    getItem: () => {
      throw new Error('SecurityError')
    },
    setItem: () => {
      throw new Error('SecurityError')
    },
    removeItem: () => {},
  }

  theme.init({ store: blocked, root, matchMedia: () => fakeMedia(false) })
  expect(theme.preference).toBe('system')

  expect(() => theme.choose('light', { store: blocked, root })).not.toThrow()
  expect(theme.mode).toBe('light')

  theme.init({
    store: memoryStore({ [THEME_KEY]: 'blue' }),
    root,
    matchMedia: () => fakeMedia(false),
  })
  expect(theme.preference).toBe('system')
  theme.choose('blue', { store: memoryStore(), root })
  expect(theme.preference).toBe('system')
})

test('모드 결정 규칙', () => {
  expect(resolveMode('light', false)).toBe('light')
  expect(resolveMode('dark', true)).toBe('dark')
  expect(resolveMode('system', true)).toBe('light')
  expect(resolveMode('system', false)).toBe('dark')
})

test('첫 화면 스크립트와 CSS가 모듈과 같은 키와 색을 쓴다', () => {
  const html = readFileSync(
    new URL('../../index.html', import.meta.url),
    'utf8',
  )
  const css = readFileSync(
    new URL('../styles/theme.css', import.meta.url),
    'utf8',
  )

  expect(html).toContain(`localStorage.getItem('${THEME_KEY}')`)
  expect(html).toContain(THEME_COLORS.light)
  expect(html).toContain(THEME_COLORS.dark)
  expect(css).toContain(`--qk-bg: ${THEME_COLORS.dark}`)
  expect(css).toContain(`--qk-bg: ${THEME_COLORS.light}`)

  // 라이트 값은 data-theme과 기기 설정 두 곳에 있다. 둘이 어긋나지 않게 한다.
  const block = (start) =>
    css.slice(
      css.indexOf('{', css.indexOf(start)) + 1,
      css.indexOf('}', css.indexOf(start)),
    )
  const tokens = (text) =>
    text
      .split(';')
      .map((line) => line.trim())
      .filter(Boolean)
  const lightBlock = tokens(block(":root[data-theme='light']"))
  const systemBlock = tokens(block(":root:not([data-theme='dark'])"))
  expect(systemBlock).toEqual(lightBlock)
})
