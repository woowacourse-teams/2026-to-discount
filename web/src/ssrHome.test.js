// 서버가 지금 쓰는 카드(B)를 그린다(#546). 서버 HTML에 시안 카드가 있고 옛 카드가 없다.
// esbuild로 entry-server를 묶어 render(데이터)를 부른다. 되돌림 방지 검사(숨김 스타일, 쿠폰 CSS 링크)도 여기서 한다.
import test from 'node:test'
import assert from 'node:assert/strict'
import path from 'node:path'
import { readFile } from 'node:fs/promises'
import { fileURLToPath, pathToFileURL } from 'node:url'
import { build } from 'esbuild'

const here = path.dirname(fileURLToPath(import.meta.url))
const web = path.join(here, '..')
const out = path.join(web, 'node_modules', '.cache', 'chip-test', 'entry-server.mjs')
await build({
  entryPoints: [path.join(here, 'entry-server.jsx')], outfile: out, bundle: true, format: 'esm', platform: 'node',
  jsx: 'automatic', external: ['react', 'react-dom', 'react-dom/server', 'react/jsx-runtime'], logLevel: 'silent',
  define: { 'import.meta.env': '{}' },
  loader: { '.css': 'empty', '.svg': 'dataurl', '.png': 'dataurl', '.webp': 'dataurl', '.json': 'json' },
})
const { render } = await import(pathToFileURL(out).href)

const offer = (platform, amount) => ({ platform, amount, status: 'confirmed', minOrderAmount: 18000 })
const fixture = {
  banners: [],
  brands: [{ name: '테스트치킨', offers: [offer('baemin', 7500), offer('coupangeats', 10000)] }],
}

test('서버 HTML에 시안 카드가 있고 옛 카드는 없다', async () => {
  const html = await render(fixture)
  assert.match(html, /<main class="v2"/)
  assert.match(html, /v2-card/)
  assert.doesNotMatch(html, /cc-ticket|class="cc[ "]/)
  // 양성 신호: 빈 목록이 통과하지 않게 브랜드 이름이 실제로 들어 있다.
  assert.match(html, /테스트치킨/)
})

test('index.html은 서버 HTML을 숨기지 않는다', async () => {
  const html = await readFile(path.join(web, 'index.html'), 'utf8')
  assert.doesNotMatch(html, /data-home-wait/)
})

test('서버 응답 코드에 옛 카드 CSS 링크와 재배치 스크립트가 없다', async () => {
  const ssr = await readFile(path.join(web, 'api', 'ssr.js'), 'utf8')
  const tpl = await readFile(path.join(web, 'scripts', 'ssr-template.mjs'), 'utf8')
  for (const text of [ssr, tpl]) assert.doesNotMatch(text, /coupon-card|couponCss|RELAYOUT/)
})
