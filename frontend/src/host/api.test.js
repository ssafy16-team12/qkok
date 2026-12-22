import { afterEach, beforeEach, expect, test, vi } from 'vitest'

import { clearCsrfToken } from '../api/http.js'
import { couponForm, endOfLocalDay, hostApi } from './api.js'

function reply(status, body) {
  return Promise.resolve(
    new Response(body === null ? null : JSON.stringify(body), { status }),
  )
}

beforeEach(() => {
  clearCsrfToken()
  vi.stubGlobal('fetch', vi.fn())
})

afterEach(() => {
  vi.unstubAllGlobals()
})

test('경품 생성은 CSRF 토큰과 함께 type, prizeName, capacity를 보낸다', async () => {
  fetch
    .mockReturnValueOnce(reply(200, { token: 'csrf-1' }))
    .mockReturnValueOnce(reply(201, { id: 7, status: 'SCHEDULED' }))

  const created = await hostApi.createGiveaway(3, {
    type: 'FIRST_COME',
    prizeName: '아메리카노',
    capacity: 5,
  })

  expect(created).toEqual({ id: 7, status: 'SCHEDULED' })
  const [path, init] = fetch.mock.calls[1]
  expect(path).toBe('/api/events/3/giveaways')
  expect(init.method).toBe('POST')
  expect(init.headers['X-XSRF-TOKEN']).toBe('csrf-1')
  expect(JSON.parse(init.body)).toEqual({
    type: 'FIRST_COME',
    prizeName: '아메리카노',
    capacity: 5,
  })
})

test('질문 묶음 조회는 상태를 쉼표로 이어 보낸다', async () => {
  fetch.mockReturnValueOnce(reply(200, []))

  await hostApi.findQuestionGroups(3, ['OPEN', 'ANSWERING', 'ANSWERED'])

  expect(fetch.mock.calls[0][0]).toBe(
    '/api/events/3/question-groups?status=OPEN,ANSWERING,ANSWERED',
  )
})

test('쿠폰 등록은 multipart로 보내고 Content-Type은 브라우저에 맡긴다', async () => {
  fetch
    .mockReturnValueOnce(reply(200, { token: 'csrf-1' }))
    .mockReturnValueOnce(
      reply(201, { created: [{ couponId: 1 }], duplicates: [] }),
    )
  const form = couponForm(
    [{ file: new File(['x'], 'a.png'), code: ' CODE-1 ' }],
    '',
  )

  await hostApi.registerCoupons(9, form)

  const [path, init] = fetch.mock.calls[1]
  expect(path).toBe('/api/giveaways/9/coupons')
  expect(init.body).toBe(form)
  expect(init.headers['Content-Type']).toBeUndefined()
})

test('쿠폰 삭제의 204는 null로 끝난다', async () => {
  fetch
    .mockReturnValueOnce(reply(200, { token: 'csrf-1' }))
    .mockReturnValueOnce(reply(204, null))

  await expect(hostApi.deleteCoupon(4)).resolves.toBeNull()
  expect(fetch.mock.calls[1][1].method).toBe('DELETE')
})

test('쿠폰 양식은 파일과 코드를 같은 순서로 짝짓고 코드 앞뒤 공백을 뺀다', () => {
  const first = new File(['1'], '1.png')
  const second = new File(['2'], '2.jpg')

  const form = couponForm(
    [
      { file: first, code: ' A ' },
      { file: second, code: 'B' },
    ],
    '',
  )

  expect(form.getAll('files').map((file) => file.name)).toEqual([
    '1.png',
    '2.jpg',
  ])
  expect(form.getAll('codes')).toEqual(['A', 'B'])
  expect(form.has('expiresAt')).toBe(false)
})

test('유효기간은 고른 날짜의 지역 시간 하루 끝으로 보낸다', () => {
  const form = couponForm(
    [{ file: new File(['1'], '1.png'), code: 'A' }],
    '2027-01-31',
  )

  expect(form.get('expiresAt')).toBe(
    new Date(2027, 0, 31, 23, 59, 59).toISOString(),
  )
  expect(endOfLocalDay('2027-01-31').getDate()).toBe(31)
})

test('AI 답변 초안은 CSRF 토큰과 함께 지시문을 묶음 경로로 보낸다', async () => {
  fetch
    .mockReturnValueOnce(reply(200, { token: 'csrf-1' }))
    .mockReturnValueOnce(
      reply(200, { draftId: 5, draft: '초안', saved: true, createdAt: 'x' }),
    )

  const draft = await hostApi.createAnswerDraft(9, '짧게')

  expect(draft.saved).toBe(true)
  const [path, init] = fetch.mock.calls[1]
  expect(path).toBe('/api/question-groups/9/answer-drafts')
  expect(init.method).toBe('POST')
  expect(init.headers['X-XSRF-TOKEN']).toBe('csrf-1')
  expect(JSON.parse(init.body)).toEqual({ instruction: '짧게' })
})
