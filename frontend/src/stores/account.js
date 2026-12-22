// 로그인한 계정의 데이터가 든 store. 로그아웃·탈퇴·세션 만료 때 모두 비워 다음 계정에 남기지 않는다.
// 화면 테마는 계정이 아니라 기기 설정이라 남긴다.
import { useBoardStore } from './board.js'
import { useCouponsStore } from './coupons.js'
import { useHostEventStore } from './hostEvent.js'
import { useHostGiveawaysStore } from './hostGiveaways.js'
import { useHostQuestionsStore } from './hostQuestions.js'
import { useMyEventsStore } from './myEvents.js'
import { useMyQuestionsStore } from './myQuestions.js'
import { useNotificationsStore } from './notifications.js'
import { useRoomStore } from './room.js'
import { useWinsStore } from './wins.js'

const ACCOUNT_STORES = [
  useRoomStore,
  useMyEventsStore,
  useWinsStore,
  useNotificationsStore,
  useBoardStore,
  useMyQuestionsStore,
  useHostEventStore,
  useHostGiveawaysStore,
  useHostQuestionsStore,
  useCouponsStore,
]

export function clearAccountData() {
  for (const useStore of ACCOUNT_STORES) {
    useStore().$reset()
  }
}
