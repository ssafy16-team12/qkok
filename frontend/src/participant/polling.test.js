import { afterEach, beforeEach, expect, test, vi } from 'vitest'

import { startPolling } from './polling.js'

beforeEach(() => {
  vi.useFakeTimers()
})

afterEach(() => {
  vi.useRealTimers()
})

test('바로 한 번 읽고, 앞 요청이 끝난 뒤 간격마다 다시 읽는다', async () => {
  const load = vi.fn(async () => {})
  const stop = startPolling(load, 10000)

  await vi.advanceTimersByTimeAsync(0)
  expect(load).toHaveBeenCalledTimes(1)
  await vi.advanceTimersByTimeAsync(10000)
  expect(load).toHaveBeenCalledTimes(2)

  stop()
  await vi.advanceTimersByTimeAsync(30000)
  expect(load).toHaveBeenCalledTimes(2)
})

test('읽기가 실패해도 다음 주기에 다시 읽는다', async () => {
  const load = vi.fn(async () => {
    throw new Error('x')
  })
  const stop = startPolling(load, 1000)

  await vi.advanceTimersByTimeAsync(1000)

  expect(load).toHaveBeenCalledTimes(2)
  stop()
})

test('읽는 중에 멈추면 다음 읽기를 예약하지 않는다', async () => {
  let finish
  const load = vi.fn(() => new Promise((resolve) => (finish = resolve)))
  const stop = startPolling(load, 1000)

  stop()
  finish()
  await vi.advanceTimersByTimeAsync(5000)

  expect(load).toHaveBeenCalledTimes(1)
})
