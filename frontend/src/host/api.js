// 호스트 화면이 부르는 서버 API(SPEC 8.2 행사·경품·기프티콘·질문).
import { api } from '../api/http.js'

export const hostApi = {
  createEvent: (title) => api.post('/api/events', { title }),
  findEvent: (eventId) => api.get(`/api/events/${eventId}`),
  startEvent: (eventId) => api.post(`/api/events/${eventId}/start`),
  endEvent: (eventId) => api.post(`/api/events/${eventId}/end`),

  findGiveaways: (eventId) => api.get(`/api/events/${eventId}/giveaways`),
  createGiveaway: (eventId, { type, prizeName, capacity }) =>
    api.post(`/api/events/${eventId}/giveaways`, { type, prizeName, capacity }),
  startGiveaway: (giveawayId) => api.post(`/api/giveaways/${giveawayId}/start`),
  closeGiveaway: (giveawayId) => api.post(`/api/giveaways/${giveawayId}/close`),

  findCoupons: (giveawayId) => api.get(`/api/giveaways/${giveawayId}/coupons`),
  registerCoupons: (giveawayId, form) =>
    api.post(`/api/giveaways/${giveawayId}/coupons`, form),
  deleteCoupon: (couponId) => api.delete(`/api/coupons/${couponId}`),

  findQuestionGroups: (eventId, statuses) =>
    api.get(
      `/api/events/${eventId}/question-groups?status=${statuses.join(',')}`,
    ),
  findUnverifiedQuestions: (eventId) =>
    api.get(`/api/events/${eventId}/questions/unverified`),
  findUngroupedQuestions: (eventId) =>
    api.get(`/api/events/${eventId}/questions/ungrouped`),
  startAnswer: (groupId) =>
    api.post(`/api/question-groups/${groupId}/answer-start`),
  endAnswer: (groupId) =>
    api.post(`/api/question-groups/${groupId}/answer-end`),
  // F1310: 호스트 지시문으로 AI 답변 초안을 만든다. saved=false면 초안만 오고 기록 저장은 실패한 것이다.
  createAnswerDraft: (groupId, instruction) =>
    api.post(`/api/question-groups/${groupId}/answer-drafts`, { instruction }),
}

/**
 * 쿠폰 등록 요청 본문. n번째 이미지와 n번째 코드가 짝이다.
 * 유효기간은 고른 날짜의 그 지역 하루 끝(23:59:59)으로 보낸다.
 */
export function couponForm(entries, expiresOn) {
  const form = new FormData()
  for (const { file, code } of entries) {
    form.append('files', file)
    form.append('codes', code.trim())
  }
  if (expiresOn) {
    form.append('expiresAt', endOfLocalDay(expiresOn).toISOString())
  }
  return form
}

/** `YYYY-MM-DD`를 그 날짜의 지역 시간 23:59:59로 바꾼다. */
export function endOfLocalDay(date) {
  const [year, month, day] = date.split('-').map(Number)
  return new Date(year, month - 1, day, 23, 59, 59)
}
