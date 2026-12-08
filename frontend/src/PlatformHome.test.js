import { expect, test } from 'vitest'
import { createSSRApp } from 'vue'
import { renderToString } from 'vue/server-renderer'

import PlatformHome from './PlatformHome.vue'

test('기본 화면을 렌더링한다', async () => {
  const html = await renderToString(createSSRApp(PlatformHome))

  expect(html).toContain('<h1>team12-platform</h1>')
})
