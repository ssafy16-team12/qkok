// 경품별 쿠폰 재고와 등록·삭제(GIFT-01~03).
import { defineStore } from 'pinia'
import { ref } from 'vue'

import { couponForm, hostApi } from '../host/api.js'

const EMPTY = { availableCount: 0, coupons: [] }

export const useCouponsStore = defineStore('coupons', () => {
  // 경품 ID(문자열) → { availableCount, coupons }
  const stocks = ref({})

  function stock(giveawayId) {
    return stocks.value[String(giveawayId)] ?? EMPTY
  }

  async function load(giveawayId) {
    stocks.value[String(giveawayId)] = await hostApi.findCoupons(giveawayId)
    return stocks.value[String(giveawayId)]
  }

  /** entries는 [{file, code}], expiresOn은 `YYYY-MM-DD` 또는 빈 값. */
  function register(giveawayId, entries, expiresOn) {
    return hostApi.registerCoupons(giveawayId, couponForm(entries, expiresOn))
  }

  function remove(couponId) {
    return hostApi.deleteCoupon(couponId)
  }

  function $reset() {
    stocks.value = {}
  }

  return { stocks, stock, load, register, remove, $reset }
})
