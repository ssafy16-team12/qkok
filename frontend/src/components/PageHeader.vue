<script setup>
// 뒤로 가기, 제목, 오른쪽 버튼 자리를 가진 화면 머리글.
defineProps({
  title: { type: String, default: '' },
  back: { type: [String, Object], default: null },
})
</script>

<template>
  <header class="page-header">
    <RouterLink
      v-if="back"
      :to="back"
      class="page-header__icon"
      aria-label="뒤로"
    >
      <svg
        width="22"
        height="22"
        viewBox="0 0 24 24"
        fill="none"
        stroke="currentColor"
        stroke-width="2"
        stroke-linecap="round"
        stroke-linejoin="round"
        aria-hidden="true"
      >
        <path d="M15 18l-6-6 6-6" />
      </svg>
    </RouterLink>
    <div class="page-header__title">
      <slot name="title">
        <h1>{{ title }}</h1>
      </slot>
    </div>
    <slot name="actions" />
  </header>
</template>

<style scoped>
.page-header {
  height: 56px;
  flex-shrink: 0;
  display: flex;
  align-items: center;
  gap: 4px;
  padding: 0 6px;
  border-bottom: 1px solid var(--qk-surface);
}

.page-header__icon {
  width: 44px;
  height: 44px;
  display: flex;
  align-items: center;
  justify-content: center;
}

.page-header__title {
  flex-grow: 1;
  min-width: 0;
  padding-left: 6px;
}

.page-header__title h1 {
  margin: 0;
  font-size: 18px;
  font-weight: 700;
}
</style>
