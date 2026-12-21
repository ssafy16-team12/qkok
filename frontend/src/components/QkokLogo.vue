<script setup>
// 로고: 손가락이 Q를 콕 누르는 모양. background는 손 뒤로 지나가는 선을 가리는 색이다.
defineProps({
  size: { type: Number, default: 24 },
  background: { type: String, default: 'var(--qk-bg)' },
})

const HAND = [
  'M18 11v-1a2 2 0 0 0-4 0',
  'M14 10V9a2 2 0 0 0-4 0v1',
  'M10 9.5V4a2 2 0 0 0-4 0v10',
  'M18 11a2 2 0 1 1 4 0v3a8 8 0 0 1-8 8h-2c-2.8 0-4.5-.86-6-2.34l-3.6-3.6a2 2 0 0 1 2.83-2.82L7 15',
]
const HAND_TRANSFORM = 'translate(12 12.6) scale(0.44) translate(-8 -2)'
</script>

<template>
  <svg
    :width="size"
    :height="size"
    viewBox="0 0 24 24"
    role="img"
    aria-label="큐콕"
  >
    <circle
      cx="12"
      cy="6.6"
      r="4.8"
      fill="none"
      stroke="var(--qk-accent-text)"
      stroke-width="2.1"
    />
    <path
      d="M15.2 9.8l2.2 2.2"
      stroke="var(--qk-accent-text)"
      stroke-width="2.1"
      stroke-linecap="round"
    />
    <g
      :transform="HAND_TRANSFORM"
      fill="none"
      :stroke="background"
      stroke-width="6.6"
      stroke-linecap="round"
      stroke-linejoin="round"
    >
      <path
        v-for="(d, index) in HAND"
        :key="d"
        :d="d"
        :fill="index === HAND.length - 1 ? background : 'none'"
      />
    </g>
    <g
      :transform="HAND_TRANSFORM"
      fill="none"
      stroke="var(--qk-accent-text)"
      stroke-width="3.2"
      stroke-linecap="round"
      stroke-linejoin="round"
    >
      <path v-for="d in HAND" :key="d" :d="d" />
    </g>
  </svg>
</template>
