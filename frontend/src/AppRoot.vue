<script setup>
import { notificationsBack } from './participant/backLinks.js'
import { useSessionStore } from './stores/session.js'

const session = useSessionStore()

// 종 아이콘으로 연 알림은 출발한 행사방과 같은 방문이다.
// from은 이미 열린 방을 유지할 때만 쓰며, 주소만으로 방을 열거나 구독하지 않는다.
function roomVisitKey(route) {
  const path =
    route.name === 'notifications'
      ? notificationsBack(route.query.from)
      : route.fullPath
  return `${session.user?.id}:${path}`
}
</script>

<template>
  <div class="qk-app">
    <RouterView v-slot="{ Component, route }">
      <!-- 방문이나 계정이 바뀌면 보관한 행사방도 해제해 기존 구독을 닫는다. -->
      <KeepAlive
        v-if="route.name === 'room' || route.name === 'notifications'"
        :key="roomVisitKey(route)"
        include="RoomPage"
      >
        <component :is="Component" v-if="session.user" :key="route.fullPath" />
      </KeepAlive>
      <component :is="Component" v-else :key="route.fullPath" />
    </RouterView>
  </div>
</template>
