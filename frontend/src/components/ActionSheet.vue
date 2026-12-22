<script setup>
import { onMounted, onBeforeUnmount, ref } from 'vue'

defineProps({ busy: Boolean })
const emit = defineEmits(['dismiss'])
const dialog = ref(null)
onMounted(() => dialog.value.showModal())
onBeforeUnmount(() => dialog.value.close())
</script>
<template>
  <dialog
    ref="dialog"
    class="qk-dialog"
    @cancel.prevent="!busy && emit('dismiss')"
  >
    <slot />
  </dialog>
</template>
