// 호스트 화면의 서버 응답 → 화면 표시 계산. 화면 컴포넌트와 분리해 단위 테스트한다.

export const ROOM_STATUS = {
  SCHEDULED: { label: '준비 중', live: false },
  LIVE: { label: 'LIVE', live: true },
  ENDED: { label: '종료', live: false },
}

export const GIVEAWAY_TYPE_LABEL = { FIRST_COME: '선착순', RANDOM: '랜덤' }

/**
 * 쿠폰 등록·삭제 가능 여부(GIFT-01·03). 서버는 진행 중인 선착순에서만 둘 다 막는다.
 * 끝난 경품(마감 선착순, 추첨 완료, 취소)은 배정할 일이 없어 등록은 막고, 남은 미배정 쿠폰 정리는 허용한다.
 */
export function couponPermissions(card) {
  if (card.type === 'FIRST_COME' && card.status === 'OPEN') {
    return {
      canRegister: false,
      canDelete: false,
      reason: '진행 중인 선착순에는 쿠폰을 등록하거나 삭제할 수 없어요',
    }
  }
  const finished =
    card.status === 'DRAWN' ||
    card.status === 'CANCELLED' ||
    (card.type === 'FIRST_COME' && card.status === 'CLOSED')
  if (finished) {
    return {
      canRegister: false,
      canDelete: true,
      reason:
        '종료 후에는 쿠폰을 등록할 수 없어요. 배정되지 않은 쿠폰은 삭제할 수 있어요',
    }
  }
  return { canRegister: true, canDelete: true, reason: '' }
}

/** 경품 카드 하나의 표시 상태와 할 수 있는 동작. */
export function giveawayCard(card, { roomLive = true } = {}) {
  const firstCome = card.type === 'FIRST_COME'
  const limit = card.effectiveCapacity ?? card.capacity
  const base = {
    id: card.id,
    typeLabel: GIVEAWAY_TYPE_LABEL[card.type] ?? card.type,
    prizeName: card.prizeName,
    active: false,
    statusLabel: '',
    detail: '',
    warning: '',
    progress: null,
    action: null,
    canManageCoupons: couponPermissions(card).canDelete,
    availableCoupons: card.availableCoupons,
  }
  switch (card.status) {
    case 'SCHEDULED': {
      const noStock = (card.availableCoupons ?? 0) === 0
      return {
        ...base,
        statusLabel: '준비됨',
        detail: `정원 ${card.capacity}명, 쿠폰 ${card.availableCoupons ?? 0}장`,
        warning: noStock ? '등록된 쿠폰이 없어 시작할 수 없어요' : '',
        action: {
          kind: 'start',
          label: '지금 시작',
          disabled: noStock || !roomLive,
        },
      }
    }
    case 'OPEN':
      if (firstCome) {
        return {
          ...base,
          active: true,
          statusLabel: '진행 중',
          detail: card.opensAt
            ? `${formatTime(card.opensAt)} 시작, 상한 ${limit}명`
            : `상한 ${limit}명`,
          winners: card.winnerCount,
          progress: limit > 0 ? Math.min(card.winnerCount / limit, 1) : 0,
          note: '자리가 차거나 쿠폰이 떨어지면 자동으로 마감돼요',
        }
      }
      return {
        ...base,
        statusLabel: '응모 받는 중',
        detail: `정원 ${card.capacity}명, 쿠폰 ${card.availableCoupons ?? 0}장`,
        action: {
          kind: 'close',
          label: '응모 마감하고 추첨',
          disabled: !roomLive,
        },
      }
    case 'CLOSED':
      return {
        ...base,
        statusLabel: firstCome ? '마감' : '추첨 중',
        detail: firstCome
          ? `${card.winnerCount}명 당첨`
          : '응모를 마감했어요. 곧 자동으로 추첨해요',
      }
    case 'DRAWN':
      return {
        ...base,
        statusLabel: '추첨 완료',
        detail: `${card.winnerCount}명 당첨`,
      }
    case 'CANCELLED':
      return {
        ...base,
        statusLabel: '취소됨',
        detail: `${card.winnerCount}명 당첨`,
      }
    default:
      return { ...base, statusLabel: card.status }
  }
}

/** 진행 중 → 준비됨 → 끝난 경품 순, 같은 상태는 최근에 만든 것부터. */
export function sortGiveaways(cards) {
  const rank = { OPEN: 0, SCHEDULED: 1, CLOSED: 2, DRAWN: 3, CANCELLED: 4 }
  return [...cards].sort(
    (left, right) =>
      (rank[left.status] ?? 5) - (rank[right.status] ?? 5) ||
      right.id - left.id,
  )
}

/** 대시보드 경품 요약. 진행 중 선착순을 먼저, 없으면 응모 중 랜덤, 없으면 개수. */
export function giveawaySummary(cards) {
  const firstCome = cards.find(
    (card) => card.type === 'FIRST_COME' && card.status === 'OPEN',
  )
  if (firstCome) {
    const limit = firstCome.effectiveCapacity ?? firstCome.capacity
    return `선착순 진행 중, ${firstCome.winnerCount} / ${limit}명`
  }
  const random = cards.filter(
    (card) => card.type === 'RANDOM' && card.status === 'OPEN',
  ).length
  if (random > 0) {
    return `랜덤 응모 받는 중 ${random}개`
  }
  return cards.length > 0
    ? `전체 ${cards.length}건`
    : '선착순이나 랜덤 추첨을 만들어 보세요'
}

/** 대시보드 쿠폰 요약. 아직 끝나지 않은 경품의 배정 가능 쿠폰 합. */
export function availableCouponTotal(cards) {
  return cards
    .filter((card) => card.status === 'SCHEDULED' || card.status === 'OPEN')
    .reduce((sum, card) => sum + (card.availableCoupons ?? 0), 0)
}

export const QUESTION_FILTERS = [
  { key: 'ALL', label: '전체', statuses: ['OPEN', 'ANSWERING', 'ANSWERED'] },
  { key: 'OPEN', label: '대기', statuses: ['OPEN'] },
  { key: 'ANSWERING', label: '답변 중', statuses: ['ANSWERING'] },
  { key: 'ANSWERED', label: '완료', statuses: ['ANSWERED'] },
]

export function questionCounts(groups) {
  const counts = { ALL: groups.length, OPEN: 0, ANSWERING: 0, ANSWERED: 0 }
  for (const group of groups) {
    if (group.status in counts) {
      counts[group.status] += 1
    }
  }
  return counts
}

/** 답변 중을 맨 위에, 나머지는 서버 순서(질문자 수 내림차순)를 유지한다. */
export function sortQuestionGroups(groups) {
  const rank = { ANSWERING: 0, OPEN: 1, ANSWERED: 2 }
  return groups
    .map((group, index) => ({ group, index }))
    .sort(
      (left, right) =>
        (rank[left.group.status] ?? 3) - (rank[right.group.status] ?? 3) ||
        left.index - right.index,
    )
    .map(({ group }) => group)
}

/** 아직 묶이지 않은 채팅 요약(QA-07·08). 판별 실패 후보와 미분류를 구분한다. */
export const UNASSIGNED_STAGES = [
  { stage: 'UNVERIFIED', label: 'AI 판별 실패' },
  { stage: 'CANDIDATE', label: 'AI 분류 대기' },
  { stage: 'PENDING_EMBED', label: '묶기 대기' },
  { stage: 'FAILED', label: '묶기 실패' },
]

/** 단계별 질문 원문. 호스트가 읽기 전용으로 확인한다(서버 순서: 최근 수신부터). */
export function unassignedGroups(questions) {
  return UNASSIGNED_STAGES.map(({ stage, label }) => {
    const items = questions.filter((question) => question.stage === stage)
    return { stage, label, count: items.length, items }
  })
}

export const COUPON_STATUS_LABEL = {
  AVAILABLE: '배정 가능',
  ASSIGNED: '배정됨',
  CLAIMED: '수령 완료',
}

export function couponRow(coupon, now = new Date()) {
  const expired = coupon.expiresAt !== null && new Date(coupon.expiresAt) <= now
  const available = coupon.status === 'AVAILABLE' && !expired
  let label = COUPON_STATUS_LABEL[coupon.status] ?? coupon.status
  if (coupon.status === 'AVAILABLE' && expired) {
    label = '만료됨'
  } else if (coupon.assignedTo) {
    label = `${label}, ${coupon.assignedTo}`
  }
  return {
    id: coupon.couponId,
    label,
    available,
    deletable: coupon.status === 'AVAILABLE',
    expiry: coupon.expiresAt
      ? `${formatDate(coupon.expiresAt)}까지`
      : '기한 없음',
  }
}

/** 배정 가능한 쿠폰 중 가장 빠른 만료일(`M/D`). 없으면 null. */
export function earliestExpiry(coupons, now = new Date()) {
  const times = coupons
    .filter((coupon) => coupon.status === 'AVAILABLE' && coupon.expiresAt)
    .map((coupon) => new Date(coupon.expiresAt))
    .filter((date) => date > now)
    .sort((left, right) => left - right)
  if (times.length === 0) {
    return null
  }
  return `${times[0].getMonth() + 1}/${times[0].getDate()}`
}

export function formatDate(value) {
  const date = new Date(value)
  return `${date.getFullYear()}년 ${date.getMonth() + 1}월 ${date.getDate()}일`
}

export function formatTime(value) {
  const date = new Date(value)
  return `${pad(date.getHours())}:${pad(date.getMinutes())}`
}

/** 날짜 입력(`<input type="date">`)이 쓰는 지역 날짜 `YYYY-MM-DD`. */
export function localDateInput(date) {
  return `${date.getFullYear()}-${pad(date.getMonth() + 1)}-${pad(date.getDate())}`
}

function pad(number) {
  return String(number).padStart(2, '0')
}
