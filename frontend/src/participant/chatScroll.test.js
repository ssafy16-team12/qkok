import { expect, test } from 'vitest'

import { atBottom, scrollsTo } from './chatScroll.js'

test('맨 아래에서 80px 안쪽이면 따라가는 중으로 본다', () => {
  expect(
    atBottom({ scrollHeight: 1000, scrollTop: 600, clientHeight: 400 }),
  ).toBe(true)
  expect(
    atBottom({ scrollHeight: 1000, scrollTop: 530, clientHeight: 400 }),
  ).toBe(true)
  expect(
    atBottom({ scrollHeight: 1000, scrollTop: 300, clientHeight: 400 }),
  ).toBe(false)
})

test('따라가는 중이면 위에 배너가 생겨 목록이 줄어도 새 채팅을 따라간다', () => {
  // 맨 아래에서 사용자가 스크롤한 시점에 따라가는 중이 정해진다.
  const following = atBottom({
    scrollHeight: 1000,
    scrollTop: 600,
    clientHeight: 400,
  })
  // 배너(약 120px)가 생겨 목록 높이가 줄면 맨 아래와의 거리가 벌어지지만, 사용자는 스크롤하지 않았다.
  const shrunk = { scrollHeight: 1040, scrollTop: 600, clientHeight: 280 }
  expect(atBottom(shrunk)).toBe(false)

  expect(scrollsTo('incoming', following)).toBe(true)
})

test('위로 올려 읽는 중에는 새 채팅을 따라가지 않고, 내 채팅은 항상 따라간다', () => {
  expect(scrollsTo('incoming', false)).toBe(false)
  expect(scrollsTo('mine', false)).toBe(true)
  expect(scrollsTo(null, true)).toBe(false)
})
