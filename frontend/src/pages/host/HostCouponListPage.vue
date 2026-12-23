<script setup>
import { computed } from 'vue'

import BottomNav from '../../components/BottomNav.vue'
import KokArt from '../../components/KokArt.vue'
import HostHeader from '../../components/host/HostHeader.vue'
import { useHostGiveawayList } from '../../host/giveaways.js'
import {
  availableCouponTotal,
  couponPermissions,
  giveawayCard,
} from '../../host/model.js'

const props = defineProps({ eventId: { type: String, required: true } })
const { cards, loaded, live, error } = useHostGiveawayList(props.eventId)
const inventory = computed(() =>
  cards.value.map((card) => {
    const { typeLabel, statusLabel } = giveawayCard(card)
    const { canRegister, canDelete } = couponPermissions(card)
    return {
      id: card.id,
      name: card.prizeName,
      typeLabel,
      statusLabel,
      count: card.availableCoupons,
      canRegister,
      readOnly: !canDelete,
    }
  }),
)
</script>

<template>
  <div class="host-page">
    <HostHeader
      :back="{ name: 'host-event', params: { eventId } }"
      title="쿠폰 관리"
    />
    <main class="host-main">
      <p v-if="error" class="qk-error" role="alert">{{ error }}</p>
      <p v-else-if="!loaded" role="status">쿠폰 재고를 불러오고 있어요</p>
      <template v-else>
        <section class="qk-stage stock">
          <div>
            <h2>배정 가능한 쿠폰</h2>
            <strong>{{ availableCouponTotal(cards) }}장</strong>
            <p>준비·진행 중인 건만 합산</p>
          </div>
          <KokArt name="ticket" size="35%" motion="float" />
        </section>
        <section v-if="inventory.length" class="qk-card inventory">
          <h2 class="qk-subtitle">경품별 쿠폰</h2>
          <RouterLink
            v-for="item in inventory"
            :key="item.id"
            :to="{
              name: 'host-coupons',
              params: { eventId, giveawayId: item.id },
              query: { from: 'coupons' },
            }"
            class="qk-row"
          >
            <KokArt :prize="item.name" :size="48" />
            <div>
              <small>{{ item.typeLabel }} · {{ item.statusLabel }}</small>
              <strong>{{ item.name }}</strong>
              <small v-if="item.readOnly">조회만 가능</small>
              <small v-else-if="item.canRegister" class="host-accent"
                >쿠폰 등록·삭제</small
              >
              <small v-else>미배정 쿠폰만 삭제 가능</small>
            </div>
            <span class="inventory__count">재고 {{ item.count }}장</span>
          </RouterLink>
        </section>
        <section v-else class="qk-card empty">
          <h2 class="qk-subtitle">쿠폰을 등록할 대상이 없어요</h2>
          <p v-if="live" class="qk-caption">
            선착순이나 랜덤 추첨을 먼저 만들어 주세요.
          </p>
          <RouterLink
            v-if="live"
            :to="{ name: 'host-giveaways', params: { eventId } }"
            class="qk-btn qk-btn--ink qk-btn--block"
            >선착순·추첨으로 이동</RouterLink
          >
        </section>
      </template>
    </main>
    <BottomNav group="host" />
  </div>
</template>

<style scoped>
.stock {
  display: flex;
  align-items: center;
  justify-content: space-between;
  flex: none;
  border-radius: 24px;
  padding: 18px 12px 18px 22px;
}
.stock h2 {
  font-size: 16px;
}
.stock strong {
  font-size: 36px;
  letter-spacing: -0.04em;
}
.stock p {
  font-size: 13px;
}
.inventory h2 {
  margin-bottom: 8px;
}
.inventory .qk-row {
  gap: 8px;
  padding: 14px 0;
}
.inventory .qk-row::after {
  margin-left: 2px;
}
.inventory strong {
  display: block;
  overflow-wrap: anywhere;
}
.inventory small {
  font-size: 12px;
}
.inventory__count {
  margin-left: auto;
  flex: none;
  font-size: 14px;
}
.empty {
  text-align: center;
}
.empty a {
  margin-top: 16px;
}
</style>
