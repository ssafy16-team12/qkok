import { expect, test } from 'vitest'

import {
  availableCouponTotal,
  couponRow,
  earliestExpiry,
  giveawayCard,
  giveawaySummary,
  localDateInput,
  questionCounts,
  sortGiveaways,
  sortQuestionGroups,
  couponPermissions,
  unassignedGroups,
} from './model.js'

function card(overrides) {
  return {
    id: 1,
    type: 'FIRST_COME',
    prizeName: '아메리카노',
    capacity: 30,
    effectiveCapacity: null,
    winnerCount: 0,
    status: 'SCHEDULED',
    availableCoupons: 3,
    opensAt: null,
    ...overrides,
  }
}

test('쿠폰이 없는 준비 선착순은 시작을 막고 쿠폰 등록을 안내한다', () => {
  const view = giveawayCard(card({ availableCoupons: 0 }))

  expect(view.action).toEqual({
    kind: 'start',
    label: '지금 시작',
    disabled: true,
  })
  expect(view.warning).toBe('등록된 쿠폰이 없어 시작할 수 없어요')
  expect(view.canManageCoupons).toBe(true)
})

test('행사가 진행 중이 아니면 준비 선착순과 응모 중 랜덤의 동작을 막는다', () => {
  expect(giveawayCard(card(), { roomLive: false }).action.disabled).toBe(true)
  expect(
    giveawayCard(card({ type: 'RANDOM', status: 'OPEN' }), { roomLive: false })
      .action.disabled,
  ).toBe(true)
})

test('진행 중 선착순은 확정 상한 대비 당첨 수를 보여 주고 쿠폰 관리를 막는다', () => {
  const view = giveawayCard(
    card({ status: 'OPEN', effectiveCapacity: 20, winnerCount: 5 }),
  )

  expect(view.active).toBe(true)
  expect(view.progress).toBe(0.25)
  expect(view.winners).toBe(5)
  expect(view.detail).toBe('상한 20명')
  expect(view.action).toBeNull()
  expect(view.canManageCoupons).toBe(false)
})

test('응모 중 랜덤은 마감 동작을, 마감된 랜덤은 자동 추첨 안내를 보여 준다', () => {
  expect(
    giveawayCard(card({ type: 'RANDOM', status: 'OPEN' })).action.kind,
  ).toBe('close')
  const closed = giveawayCard(card({ type: 'RANDOM', status: 'CLOSED' }))
  expect(closed.statusLabel).toBe('추첨 중')
  expect(closed.action).toBeNull()
})

test('경품은 진행 중, 준비됨, 끝난 순서이고 같은 상태는 최근 것부터다', () => {
  const sorted = sortGiveaways([
    card({ id: 1, status: 'DRAWN' }),
    card({ id: 2, status: 'SCHEDULED' }),
    card({ id: 3, status: 'OPEN' }),
    card({ id: 4, status: 'SCHEDULED' }),
  ])

  expect(sorted.map((item) => item.id)).toEqual([3, 4, 2, 1])
})

test('대시보드 요약은 진행 중 선착순을 먼저, 쿠폰은 끝나지 않은 경품만 센다', () => {
  const cards = [
    card({
      id: 1,
      status: 'OPEN',
      effectiveCapacity: 30,
      winnerCount: 18,
      availableCoupons: 12,
    }),
    card({ id: 2, type: 'RANDOM', status: 'OPEN', availableCoupons: 3 }),
    card({ id: 3, status: 'CLOSED', availableCoupons: 7 }),
  ]

  expect(giveawaySummary(cards)).toBe('선착순 진행 중, 18 / 30명')
  expect(giveawaySummary([cards[1]])).toBe('랜덤 응모 받는 중 1개')
  expect(giveawaySummary([])).toBe('선착순이나 랜덤 추첨을 만들어 보세요')
  expect(availableCouponTotal(cards)).toBe(15)
})

test('질문 묶음은 상태별로 세고 답변 중을 맨 위에 둔다', () => {
  const groups = [
    { groupId: 1, status: 'OPEN' },
    { groupId: 2, status: 'ANSWERED' },
    { groupId: 3, status: 'ANSWERING' },
    { groupId: 4, status: 'OPEN' },
  ]

  expect(questionCounts(groups)).toEqual({
    ALL: 4,
    OPEN: 2,
    ANSWERING: 1,
    ANSWERED: 1,
  })
  expect(sortQuestionGroups(groups).map((group) => group.groupId)).toEqual([
    3, 1, 4, 2,
  ])
})

test('묶이지 않은 질문은 단계별로 원문을 보존하고 판별 실패와 분류 대기를 구분한다', () => {
  const groups = unassignedGroups([
    { questionId: 4, text: '자료 공유돼요?', stage: 'UNVERIFIED' },
    { questionId: 3, text: '다시보기 있나요', stage: 'UNVERIFIED' },
    { questionId: 2, text: '몇 시에 끝나요', stage: 'CANDIDATE' },
    { questionId: 1, text: '2부는 언제?', stage: 'PENDING_EMBED' },
  ])

  expect(groups.map((item) => [item.label, item.count])).toEqual([
    ['AI 판별 실패', 2],
    ['AI 분류 대기', 1],
    ['묶기 대기', 1],
    ['묶기 실패', 0],
  ])
  expect(groups[0].items.map((item) => item.text)).toEqual([
    '자료 공유돼요?',
    '다시보기 있나요',
  ])
  expect(groups[1].items[0].text).toBe('몇 시에 끝나요')
  expect(groups[3].items).toEqual([])
})

test('쿠폰은 진행 중 선착순에서만 등록·삭제를 막고, 끝난 경품은 삭제만 허용한다', () => {
  expect(couponPermissions(card({ status: 'OPEN' }))).toMatchObject({
    canRegister: false,
    canDelete: false,
  })
  for (const status of ['SCHEDULED', 'OPEN', 'CLOSED']) {
    expect(couponPermissions(card({ type: 'RANDOM', status }))).toMatchObject({
      canRegister: true,
      canDelete: true,
    })
  }
  expect(couponPermissions(card({ status: 'SCHEDULED' })).canRegister).toBe(
    true,
  )
  for (const finished of [
    card({ status: 'CLOSED' }),
    card({ type: 'RANDOM', status: 'DRAWN' }),
    card({ status: 'CANCELLED' }),
  ]) {
    expect(couponPermissions(finished)).toMatchObject({
      canRegister: false,
      canDelete: true,
    })
    expect(giveawayCard(finished, { roomLive: false }).canManageCoupons).toBe(
      true,
    )
  }
})

test('쿠폰 행은 만료와 배정 상태를 구분하고 배정 가능일 때만 삭제할 수 있다', () => {
  const now = new Date('2027-01-10T00:00:00Z')

  const available = couponRow(
    { couponId: 1, status: 'AVAILABLE', assignedTo: null, expiresAt: null },
    now,
  )
  expect(available).toMatchObject({
    label: '배정 가능',
    available: true,
    deletable: true,
    expiry: '기한 없음',
  })

  const expired = couponRow(
    {
      couponId: 2,
      status: 'AVAILABLE',
      assignedTo: null,
      expiresAt: '2027-01-01T00:00:00Z',
    },
    now,
  )
  expect(expired).toMatchObject({
    label: '만료됨',
    available: false,
    deletable: true,
  })

  const assigned = couponRow(
    { couponId: 3, status: 'ASSIGNED', assignedTo: '민*', expiresAt: null },
    now,
  )
  expect(assigned).toMatchObject({ label: '배정됨, 민*', deletable: false })
})

test('가장 빠른 만료는 아직 지나지 않은 배정 가능 쿠폰만 본다', () => {
  const now = new Date(2027, 0, 10)
  const coupons = [
    { status: 'AVAILABLE', expiresAt: new Date(2027, 0, 5).toISOString() },
    { status: 'ASSIGNED', expiresAt: new Date(2027, 0, 12).toISOString() },
    { status: 'AVAILABLE', expiresAt: new Date(2027, 0, 31).toISOString() },
    { status: 'AVAILABLE', expiresAt: null },
  ]

  expect(earliestExpiry(coupons, now)).toBe('1/31')
  expect(earliestExpiry([], now)).toBeNull()
})

test('날짜 입력값은 UTC가 아닌 지역 날짜다', () => {
  expect(localDateInput(new Date(2027, 0, 5, 0, 30))).toBe('2027-01-05')
})
