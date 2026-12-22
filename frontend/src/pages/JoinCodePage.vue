<script setup>
import JoinCodeForm from '../components/JoinCodeForm.vue'
import KokArt from '../components/KokArt.vue'
import PageHeader from '../components/PageHeader.vue'
</script>
<template>
  <div class="qk-screen">
    <main class="qk-stage">
      <PageHeader back="/" />
      <h1 class="qk-stage__title">참여 코드를<br />입력해 주세요</h1>
      <p>방송 화면이나 설명란에 있는 8자리 코드예요.</p>
      <KokArt name="kok" size="65%" motion="float" />
    </main>
    <div class="qk-stack"><JoinCodeForm /></div>
  </div>
</template>
<style scoped>
main {
  flex: 1;
  display: flex;
  flex-direction: column;
}
p {
  margin: 16px 24px;
}
.kok {
  margin: auto auto 0;
}
.qk-stack {
  padding-top: 16px;
}
</style>
