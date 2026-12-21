<script setup>
defineProps({
  back: { type: [String, Object], required: true },
  close: { type: Boolean, default: false },
  title: { type: String, default: '' },
  subtitle: { type: String, default: '' },
  bordered: { type: Boolean, default: true },
})
</script>

<template>
  <header class="host-header" :class="{ 'host-header--bordered': bordered }">
    <RouterLink
      :to="back"
      :aria-label="close ? '닫기' : '뒤로'"
      class="host-header__back"
    >
      <svg
        v-if="close"
        width="22"
        height="22"
        viewBox="0 0 24 24"
        fill="none"
        stroke="currentColor"
        stroke-width="2"
        stroke-linecap="round"
        aria-hidden="true"
      >
        <path d="M18 6L6 18M6 6l12 12" />
      </svg>
      <svg
        v-else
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
    <div class="host-header__body">
      <slot name="title">
        <h1 v-if="title" class="host-header__title">{{ title }}</h1>
        <span v-if="subtitle" class="host-header__subtitle">{{
          subtitle
        }}</span>
      </slot>
    </div>
    <slot name="action" />
  </header>
</template>

<style scoped>
.host-header {
  height: 56px;
  flex-shrink: 0;
  display: flex;
  align-items: center;
  gap: 4px;
  padding: 0 10px 0 6px;
}

.host-header--bordered {
  border-bottom: 1px solid var(--qk-surface);
}

.host-header__back {
  width: 44px;
  height: 44px;
  flex-shrink: 0;
  display: flex;
  align-items: center;
  justify-content: center;
}

.host-header__body {
  flex-grow: 1;
  min-width: 0;
  display: flex;
  flex-direction: column;
  gap: 1px;
}

.host-header__title {
  margin: 0;
  font-size: 18px;
  font-weight: 700;
  letter-spacing: -0.5px;
}

.host-header__subtitle {
  font-size: 12px;
  color: var(--qk-text-muted);
}
</style>
