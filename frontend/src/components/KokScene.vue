<script setup>
import KokArt from './KokArt.vue'

defineProps({
  scene: { type: String, required: true },
  prize: { type: String, default: '' },
})
// 아트보드의 390px 폭을 기준으로 소품과 캐릭터의 비율과 겹치는 순서를 유지한다.
const scenes = {
  login: [
    ['ticket', 18, 54, 96, 'float'],
    ['gift', 256, 0, 128, 'float'],
    ['white', 117, 200, 150],
    ['q', 154, 190, 262, 'float'],
    ['kok', -12, 228, 250, 'float'],
    ['coffee', 176, 390, 104],
  ],
  home: [
    ['white', 114, 102, 86],
    ['q', 164, 9, 212, 'hop'],
  ],
  events: [
    ['host', 102, 68, 106],
    ['q', 180, 10, 190, 'float'],
  ],
  join: [
    ['host', 14, 38, 150],
    ['mic', 118, 112, 84],
    ['q', 174, 0, 224, 'float'],
  ],
  wait: [
    ['sleeping-white', 256, 49, 116],
    ['sleep', 9, 1, 316],
  ],
  end: [
    ['back', 40, 0, 198, 'nod'],
    ['goodbye', 206, 25, 160, 'float'],
  ],
  win: [
    ['gift', 4, 133, 134, 'float'],
    ['prize', 258, 136, 130, 'float'],
    ['win', 49, 0, 286, 'hop'],
  ],
  question: [
    ['kok', 0, 0, 178, 'nod'],
    ['host', 254, 39, 118],
    ['mic', 212, 92, 62],
  ],
  board: [
    ['prize', 191, 0, 196, 'float'],
    ['kok', 10, 75, 124, 'nod'],
  ],
  ticket: [
    ['prize', 128, 0, 236],
    ['win', 24, 100, 122, 'hop'],
  ],
  empty: [
    ['ticket', 260, 0, 104, 'float'],
    ['empty', 39, 123, 308],
  ],
  push: [
    ['bell', 40, 0, 206, 'float'],
    ['push', 212, 49, 156, 'float'],
  ],
  create: [
    ['guest', 20, 112, 90],
    ['mic', 92, 102, 112],
    ['host', 162, 0, 236, 'float'],
  ],
  ready: [
    ['white', 8, 67, 128],
    ['q', 92, 91, 140, 'float'],
    ['host', 170, 0, 228, 'float'],
  ],
  draft: [
    ['host', 208, 0, 150],
    ['mic', 150, 56, 84],
  ],
  hostEnd: [
    ['gift', 10, 40, 150, 'float'],
    ['win', 127, 82, 116, 'hop'],
    ['host', 192, 0, 206, 'float'],
  ],
}
</script>
<template>
  <div class="scene" aria-hidden="true">
    <KokArt
      v-for="([name, x, y, w, motion], index) in scenes[scene]"
      :key="index"
      :name="name === 'prize' ? 'gift' : name"
      :prize="name === 'prize' ? prize : ''"
      :motion="motion || 'breath'"
      :size="w / 3.9 + '%'"
      :style="{ left: x / 3.9 + '%', top: y / 3.9 + 'cqw' }"
    />
  </div>
</template>
<style scoped>
.scene {
  position: relative;
  width: 100%;
  container-type: inline-size;
  pointer-events: none;
}
.scene .kok {
  position: absolute;
}
</style>
