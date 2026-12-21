// 실시간 이벤트를 받지 않는 화면(경품 현황판, 내 질문)을 열려 있는 동안 주기적으로 다시 읽는다.
// 앞 요청이 끝난 뒤에 다음을 예약해 요청이 겹치지 않는다. 돌려준 함수로 멈춘다.
export function startPolling(load, intervalMs) {
  let stopped = false
  let timer = null

  async function tick() {
    try {
      await load()
    } catch {
      // 화면이 오류를 보인다. 다음 주기에 다시 읽는다.
    }
    if (!stopped) {
      timer = setTimeout(tick, intervalMs)
    }
  }

  tick()
  return () => {
    stopped = true
    clearTimeout(timer)
  }
}
