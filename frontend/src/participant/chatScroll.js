// 채팅 목록 자동 스크롤 판단.
// "맨 아래를 따라가는 중"은 사용자가 스크롤할 때만 정한다. 위에 경품 배너가 생겨 목록 높이가 줄면
// 맨 아래와의 거리가 벌어지지만, 그 순간의 거리로 다시 판단하면 읽는 중으로 오판해 따라가기를 멈춘다.

const NEAR_BOTTOM = 80

/** 맨 아래에서 80px 안쪽이면 따라가는 중이다. 스크롤 이벤트에서만 부른다. */
export function atBottom({ scrollHeight, scrollTop, clientHeight }) {
  return scrollHeight - scrollTop - clientHeight < NEAR_BOTTOM
}

/** 목록 변화(scrollChange 결과)에 맨 아래로 내릴지. 내 채팅은 항상, 새 채팅은 따라가는 중일 때만. */
export function scrollsTo(change, following) {
  return change === 'mine' || (change === 'incoming' && following)
}
