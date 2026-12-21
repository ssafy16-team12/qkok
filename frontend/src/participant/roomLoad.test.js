import { expect, test } from 'vitest'

import { ApiError } from '../api/http.js'
import { loadFailure } from './roomLoad.js'

const unavailable = new ApiError(503, 'X', '잠시 뒤 다시')

test('처음 읽기에 실패하면 화면 대신 오류를 보인다', () => {
  expect(loadFailure(unavailable, false)).toEqual({
    block: '잠시 뒤 다시',
    notice: '',
  })
  expect(loadFailure(new ApiError(403, 'NOT_JOINED', 'x'), false).block).toBe(
    '입장하지 않은 행사예요. 참여 코드로 먼저 입장해 주세요.',
  )
})

test('이미 화면을 보이는 중 다시 읽기에 실패하면 채팅방을 그대로 두고 안내만 한다', () => {
  expect(loadFailure(unavailable, true)).toEqual({
    block: '',
    notice: '최신 상태를 불러오지 못했어요.',
  })
  expect(loadFailure(new TypeError('Failed to fetch'), true).block).toBe('')
})
