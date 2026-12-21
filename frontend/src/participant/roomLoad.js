// 행사방 읽기 실패 처리. 처음 읽기가 실패하면 화면 대신 오류를 보이고,
// 이미 보이는 중(구독 승인 뒤, 경품 시작 뒤 다시 읽기)이면 채팅방을 그대로 두고 안내만 한다.
import { ApiError } from '../api/http.js'

export function loadFailure(failure, alreadyLoaded) {
  if (alreadyLoaded) {
    return { block: '', notice: '최신 상태를 불러오지 못했어요.' }
  }
  return { block: blockingMessage(failure), notice: '' }
}

function blockingMessage(failure) {
  if (failure instanceof ApiError && failure.status === 403) {
    return '입장하지 않은 행사예요. 참여 코드로 먼저 입장해 주세요.'
  }
  if (failure instanceof ApiError && failure.status === 404) {
    return '행사를 찾지 못했어요.'
  }
  return failure.message
}
