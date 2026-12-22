import { expect, test } from 'vitest'

import { notificationsBack, roomBack } from './backLinks.js'

test('알림 화면 뒤로가기는 종 아이콘을 누른 화면으로 돌아간다', () => {
  expect(notificationsBack('/events/29')).toBe('/events/29')
  expect(notificationsBack('/events/29/questions?x=1')).toBe(
    '/events/29/questions?x=1',
  )
})

test('알림 화면 뒤로가기는 돌아갈 화면이 없거나 다른 사이트면 홈이다', () => {
  expect(notificationsBack(undefined)).toBe('/')
  expect(notificationsBack('')).toBe('/')
  expect(notificationsBack('https://evil.example')).toBe('/')
  expect(notificationsBack('//evil.example')).toBe('/')
  expect(notificationsBack(['/events/1', '/events/2'])).toBe('/')
  // 알림 화면 자신으로 돌아가면 뒤로가기가 제자리에 머문다.
  expect(notificationsBack('/notifications')).toBe('/')
})

test('행사방 뒤로가기는 호스트면 대시보드, 참여자나 정보가 없으면 홈이다', () => {
  expect(roomBack({ myRole: 'HOST' }, 29)).toEqual({
    name: 'host-event',
    params: { eventId: 29 },
  })
  expect(roomBack({ myRole: 'PARTICIPANT' }, 29)).toBe('/')
  expect(roomBack(null, 29)).toBe('/')
})
