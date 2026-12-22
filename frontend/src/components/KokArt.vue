<script setup>
import { computed } from 'vue'

import { prizeArt } from '../participant/prizes.js'

const props = defineProps({
  name: { type: String, default: 'gift' },
  prize: { type: String, default: '' },
  size: { type: [Number, String], default: 56 },
  motion: { type: String, default: 'breath' },
})
// 원본 WebP에 200×200 기준의 눈 레이어를 더한다. 각 표정의 회전 중심은 눈마다 다르다.
const kok = [[98.6, 93], [140.1, 86.1], 9, 8.5]
const neutral = [[62.8, 94.4], [106.9, 95.2], 0, 8.5]
const sleep = [[84.3, 104], [136.9, 102.4], 0, 0]
const faces = {
  q: [[87.1, 61.5], [120.9, 57.5], 9, 7.5],
  kok,
  host: kok,
  guest: kok,
  neutral,
  white: neutral,
  sleep,
  'sleeping-white': sleep,
  empty: [[76.5, 61], [111.8, 61.2], 0, 7.5],
  win: [[87.3, 52.3], [120.9, 58.5], -11, 0],
  error: [[60.1, 87], [84.2, 59.6], -32, 0],
  offline: [[83.6, 111.9], [110.6, 73.8], -32, 0],
  goodbye: [[102.5, 61.3], [131.7, 62], 0, 7.5],
  push: [[72.7, 77.6], [117.6, 82.5], -8, 8.5],
}
const art = computed(() => (props.prize ? prizeArt(props.prize) : props.name))
const face = computed(() => faces[art.value])
</script>
<template>
  <span
    aria-hidden="true"
    class="kok"
    :style="{ width: typeof size === 'number' ? size + 'px' : size }"
  >
    <span class="kok__body" :class="motion">
      <img :src="'/kok/' + art + '.webp'" alt="" draggable="false" />
      <svg v-if="face" viewBox="0 0 200 200">
        <g
          v-for="([x, y], index) in face.slice(0, 2)"
          :key="index"
          :transform="'translate(' + x + ' ' + y + ') rotate(' + face[2] + ')'"
        >
          <circle
            v-if="face[3]"
            :r="face[3]"
            :fill="art === 'host' ? '#f6f3ea' : '#14201a'"
          />
          <path
            v-else
            :d="art === 'win' ? 'M-10 4q10-14 20 0' : 'M-10 0h20'"
            stroke="#14201a"
            stroke-width="6"
            stroke-linecap="round"
            fill="none"
          />
        </g>
      </svg>
    </span>
  </span>
</template>
<style scoped>
.kok {
  display: inline-block;
  position: relative;
  vertical-align: middle;
  aspect-ratio: 1;
  flex: none;
  pointer-events: none;
}
.kok__body,
img,
svg {
  position: absolute;
  inset: 0;
  width: 100%;
  height: 100%;
  display: block;
}
.kok__body {
  transform-origin: 50% 82%;
}
.float {
  animation: float 3.6s ease-in-out infinite;
}
.breath {
  animation: breath 3.1s ease-in-out infinite;
}
.hop {
  animation: hop 1.2s ease-in-out infinite;
}
.nod {
  animation: nod 2.2s ease-in-out infinite;
}
.kok:nth-child(even) .kok__body {
  animation-delay: -1.3s;
}
circle {
  animation: blink 4.6s infinite;
}
@keyframes blink {
  0%,
  51%,
  55%,
  100% {
    transform: scaleY(1);
  }
  53% {
    transform: scaleY(0.06);
  }
}
@keyframes breath {
  50% {
    transform: scale(1.015, 0.97);
  }
}
@keyframes float {
  50% {
    transform: translateY(-4%) rotate(2deg);
  }
}
@keyframes hop {
  15%,
  69% {
    transform: scale(1.04, 0.94);
  }
  40% {
    transform: translateY(-11%) rotate(4deg);
  }
}
@keyframes nod {
  50% {
    transform: rotate(-6deg);
  }
}
</style>
