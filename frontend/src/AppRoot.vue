<script setup>
import { computed, provide } from 'vue'
import { useRoute } from 'vue-router'

import { roomVisitKey } from './participant/backLinks.js'
import { useSessionStore } from './stores/session.js'

const session = useSessionStore()
const route = useRoute()

// 실제로 연 채팅방만 유지한다. 알림의 from이나 탭 주소만으로 방문을 시작하지 않는다.
const visit = computed((previous) => {
  const userId = session.user?.id
  if (userId == null) return null
  const { name, params } = route
  if (name === 'room') return { userId, eventId: params.eventId }
  if (previous?.userId !== userId) return null
  if (name === 'notifications' || name === 'my-wins') return previous
  if (
    (name === 'my-questions' || name === 'board') &&
    params.eventId === previous.eventId
  ) {
    return previous
  }
  return null
})
provide(roomVisitKey, visit)
</script>

<template>
  <div class="qk-app">
    <RouterView v-slot="{ Component }">
      <!-- 방문이나 계정이 바뀌면 보관한 행사방도 해제해 기존 구독을 닫는다. -->
      <KeepAlive
        v-if="visit"
        :key="`${visit.userId}:${visit.eventId}`"
        include="RoomPage"
      >
        <component
          :is="Component"
          :key="route.name === 'room' ? 'room' : route.fullPath"
        />
      </KeepAlive>
      <component
        :is="Component"
        v-else-if="!route.meta.requiresAuth || session.user"
        :key="route.fullPath"
      />
    </RouterView>
  </div>
</template>
