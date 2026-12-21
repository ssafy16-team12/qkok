// 호스트 화면 공통: 행사 정보와 호스트 권한 확인.
import { computed, ref } from 'vue'

import { ApiError } from '../api/http.js'
import { hostApi } from './api.js'

/** 행사를 읽고 호스트인지 확인한다. 실패 이유는 `problem`에 화면 문구로 담는다. */
export function useHostEvent(eventId) {
  const event = ref(null)
  const problem = ref('')

  async function load() {
    try {
      const found = await hostApi.findEvent(eventId)
      if (found.myRole !== 'HOST') {
        event.value = null
        problem.value = '행사 호스트만 볼 수 있는 화면이에요'
        return
      }
      event.value = found
      problem.value = ''
    } catch (error) {
      problem.value = eventProblem(error)
    }
  }

  return {
    event,
    problem,
    load,
    live: computed(() => event.value?.status === 'LIVE'),
    ended: computed(() => event.value?.status === 'ENDED'),
  }
}

export function eventProblem(error) {
  if (error instanceof ApiError) {
    if (error.status === 404) {
      return '행사를 찾을 수 없어요'
    }
    if (error.status === 403) {
      return '행사 호스트만 볼 수 있는 화면이에요'
    }
  }
  return errorMessage(error)
}

/** 서버 오류를 화면 문구로. 알려진 코드는 호스트가 할 일을 알려 주고, 나머지는 서버 문구를 쓴다. */
export function errorMessage(error) {
  if (!(error instanceof ApiError)) {
    return '서버에 연결하지 못했어요. 잠시 뒤 다시 시도해 주세요.'
  }
  return ERROR_MESSAGES[error.code] ?? error.message
}

const ERROR_MESSAGES = {
  NO_AVAILABLE_COUPON:
    '배정할 수 있는 쿠폰이 없어 시작할 수 없어요. 쿠폰을 먼저 등록해 주세요.',
  ACTIVE_FIRST_COME_EXISTS:
    '선착순은 한 번에 하나만 준비하거나 진행할 수 있어요.',
  DUPLICATE_COUPON: '이미 등록된 쿠폰 코드예요.',
  FILE_TOO_LARGE: '이미지는 5MB 이하만 올릴 수 있어요.',
  UNSUPPORTED_MEDIA_TYPE: 'PNG나 JPEG 이미지만 올릴 수 있어요.',
  CHAT_BOUNDARY_UNAVAILABLE:
    '채팅 서버와 연결이 잠시 불안정해요. 다시 시도해 주세요.',
}
