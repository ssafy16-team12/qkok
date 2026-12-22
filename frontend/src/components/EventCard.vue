<script setup>
import KokScene from './KokScene.vue'

defineProps({ event: { type: Object, default: null }, history: Boolean })
</script>
<template>
  <article class="qk-stage qk-stage--green">
    <span v-if="event?.live" class="qk-live">LIVE</span>
    <strong v-else>{{ event?.statusLabel ?? '큐콕 시작하기' }}</strong>
    <h2>{{ event?.title ?? '방송을 보면서 함께 참여해요' }}</h2>
    <slot />
    <KokScene :scene="history ? 'events' : 'home'" />
    <RouterLink class="qk-btn qk-btn--ink" :to="event?.open ?? '/join'">{{
      event ? (event.host ? '행사 관리' : '이어서 참여') : '코드로 참여'
    }}</RouterLink>
  </article>
</template>
<style scoped>
article {
  border-radius: 26px;
  padding: 20px 20px 0;
  --ground: 36%;
}
h2 {
  font-weight: 820;
  font-size: 32px;
  margin: 8px 0;
  line-height: 1.1;
}
.scene {
  aspect-ratio: 390/213;
  width: calc(100% + 40px);
  margin: -6px -20px 0;
}
a {
  position: absolute;
  left: 18px;
  bottom: 18px;
  min-height: 46px;
  padding: 0 15px;
}
</style>
