<template>
  <div class="qk-app">
    <!-- 같은 화면에서 주소의 행사 ID나 코드만 바뀌어도 화면을 새로 만들어 이전 구독과 상태를 버린다. -->
    <RouterView :key="$route.fullPath" />
  </div>
</template>
