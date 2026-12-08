import { expect, test } from 'vitest'
import { createSSRApp } from 'vue'
import { renderToString } from 'vue/server-renderer'

import PlatformHome from './PlatformHome.vue'

test('기본 화면에 서비스명을 표시한다', async () => {
  const html = await renderToString(createSSRApp(PlatformHome))

  expect(html).toContain('<h1>큐콕 (QKok)</h1>')
})
