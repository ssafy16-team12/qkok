import vue from '@vitejs/plugin-vue'
import { defineConfig } from 'vite'

// 로컬 개발은 화면(5173)과 같은 출처로 API와 Chat을 프록시해 쿠키와 Origin 검사를 운영(Nginx)과 같게 맞춘다.
const api = process.env.QKOK_API_TARGET ?? 'http://localhost:8080'
const chat = process.env.QKOK_CHAT_TARGET ?? 'http://localhost:8081'

export default defineConfig({
  plugins: [vue()],
  server: {
    proxy: {
      '/api': api,
      '/oauth2': api,
      '/login/oauth2': api,
      '/ws': { target: chat, ws: true },
    },
  },
})
