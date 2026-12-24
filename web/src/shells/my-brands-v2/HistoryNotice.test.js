import test from 'node:test'
import assert from 'node:assert/strict'
import { build } from 'esbuild'
import { fileURLToPath } from 'node:url'

// 할인 기록 탭의 세 상태를 문구가 아니라 data-state로 짚는다(#547). 실제 HistoryNotice.jsx를 react와 함께 묶어 서버 렌더로 그린다.
const compiled = await build({
  stdin: {
    contents: `import { createElement } from 'react'
import { renderToStaticMarkup } from 'react-dom/server'
import HistoryNotice from './HistoryNotice.jsx'
export const html = (state) => renderToStaticMarkup(createElement(HistoryNotice, { state, onRetry() {} }))`,
    resolveDir: fileURLToPath(new URL('.', import.meta.url)),
  },
  bundle: true, write: false, format: 'esm', platform: 'node', jsx: 'automatic',
  // data: 주소에서는 node 내장 모듈 require가 안 풀린다. react-dom/server가 쓰는 require를 이 파일 기준으로 만든다.
  banner: { js: `import { createRequire } from 'node:module'; const require = createRequire(${JSON.stringify(import.meta.url)});` },
})
const { html } = await import(`data:text/javascript;base64,${Buffer.from(compiled.outputFiles[0].text).toString('base64')}`)

test('양성 신호: 세 상태가 각자 data-state를 달고 차트와 같은 높이 자리를 쓴다', () => {
  for (const state of ['loading', 'error', 'empty']) {
    const out = html(state)
    assert.match(out, new RegExp(`data-state="${state}"`))
    assert.match(out, /class="v2-hist__chart /)
  }
})

test('다시 시도 버튼은 실패에만 있다', () => {
  assert.match(html('error'), /<button[^>]*v2-hist__retry/)
  assert.doesNotMatch(html('loading'), /<button/)
  assert.doesNotMatch(html('empty'), /<button/)
})
