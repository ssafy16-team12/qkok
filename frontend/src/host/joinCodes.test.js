import { expect, test } from 'vitest'

import { recallJoinCode, rememberJoinCode } from './joinCodes.js'

function memoryStore() {
  const values = new Map()
  return {
    getItem: (key) => values.get(key) ?? null,
    setItem: (key, value) => values.set(key, value),
  }
}

test('개설 응답의 참여 코드를 행사별로 보관하고 다시 꺼낸다', () => {
  const store = memoryStore()

  rememberJoinCode(12, 'KJ7Q29XA', store)
  rememberJoinCode(13, 'AB12CD34', store)

  expect(recallJoinCode('12', store)).toBe('KJ7Q29XA')
  expect(recallJoinCode(13, store)).toBe('AB12CD34')
  expect(recallJoinCode(14, store)).toBeNull()
})

test('최근 20개 행사만 보관한다', () => {
  const store = memoryStore()

  for (let id = 1; id <= 21; id++) {
    rememberJoinCode(id, `CODE${id}`, store)
  }

  expect(recallJoinCode(1, store)).toBeNull()
  expect(recallJoinCode(21, store)).toBe('CODE21')
})

test('저장소가 깨졌거나 막혀 있으면 코드 없이 동작한다', () => {
  const broken = { getItem: () => '{not json', setItem: () => {} }
  expect(recallJoinCode(1, broken)).toBeNull()

  const blocked = {
    getItem: () => null,
    setItem: () => {
      throw new Error('QuotaExceededError')
    },
  }
  expect(() => rememberJoinCode(1, 'X', blocked)).not.toThrow()
  expect(recallJoinCode(1, null)).toBeNull()
})
