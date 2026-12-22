import { expect, test } from 'vitest'

import { currentEvent, eventEntry } from './myEvents.js'

const joinedAt = '2026-12-22T01:00:00Z'

test('참여한 행사는 상태 이름과 행사방, 경품 현황 경로를 준다', () => {
  expect(
    eventEntry({
      id: 7,
      title: '데모데이',
      status: 'ENDED',
      myRole: 'PARTICIPANT',
      joinedAt,
    }),
  ).toMatchObject({
    statusLabel: '종료',
    live: false,
    host: false,
    open: { name: 'room', params: { eventId: 7 } },
    board: { name: 'board', params: { eventId: 7 } },
  })
  expect(
    eventEntry({
      id: 8,
      title: '진행',
      status: 'LIVE',
      myRole: 'PARTICIPANT',
      joinedAt,
    }),
  ).toMatchObject({ statusLabel: '진행 중', live: true })
  expect(
    eventEntry({
      id: 9,
      title: '준비',
      status: 'SCHEDULED',
      myRole: 'PARTICIPANT',
      joinedAt,
    }).statusLabel,
  ).toBe('준비 중')
})

test('직접 연 행사는 호스트 대시보드로 연다', () => {
  expect(
    eventEntry({
      id: 5,
      title: '내 행사',
      status: 'LIVE',
      myRole: 'HOST',
      joinedAt,
    }),
  ).toMatchObject({
    host: true,
    open: { name: 'host-event', params: { eventId: 5 } },
    board: { name: 'board', params: { eventId: 5 } },
  })
})

test('홈은 최근 참여 순서대로 진행 중인 행사를 우선하고, 없으면 시작 전 행사를 연다', () => {
  const [ended, soon, host, other] = [
    { status: 'ENDED' },
    { status: 'SCHEDULED' },
    { id: 2, status: 'LIVE', myRole: 'HOST' },
    { id: 3, status: 'LIVE' },
  ].map(eventEntry)
  expect(currentEvent([ended, soon, host, other])).toBe(host)
  expect(currentEvent([ended, soon])).toBe(soon)
  expect(currentEvent([ended])).toBeUndefined()
  expect(currentEvent(null)).toBeUndefined()
})
