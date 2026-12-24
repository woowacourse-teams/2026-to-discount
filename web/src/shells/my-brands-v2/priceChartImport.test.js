import test from 'node:test'
import assert from 'node:assert/strict'
import { readdirSync, readFileSync } from 'node:fs'
import path from 'node:path'
import { fileURLToPath } from 'node:url'

// PriceChart.jsx는 recharts를 부른다. 어디서든 정적으로 부르면 그래프 조각이 첫 화면으로 돌아온다(#543).
// 빠르게 먼저 실패하는 자리다. 빌드로 확인하는 쪽은 scripts/verify-first-paint-chunks.mjs.
const SRC = fileURLToPath(new URL('../../', import.meta.url))

function walk(dir) {
  return readdirSync(dir, { withFileTypes: true }).flatMap((e) => {
    const p = path.join(dir, e.name)
    return e.isDirectory() ? walk(p) : /\.(jsx?|mjs)$/.test(e.name) && !/\.test\.[jt]sx?$/.test(e.name) ? [p] : []
  })
}

// import 문, export ... from 문 어느 쪽이든 정적으로 PriceChart를 가리키는 꼴. 동적 import(...)는 걸리지 않는다.
const STATIC_FROM = /^\s*(?:import|export)\b[^;]*?\bfrom\s*['"][^'"]*\/PriceChart(?:\.jsx)?['"]/m
const STATIC_BARE = /^\s*import\s*['"][^'"]*\/PriceChart(?:\.jsx)?['"]/m

test('PriceChart.jsx를 정적으로 부르는 파일이 없다', () => {
  const files = walk(SRC)
  assert.ok(files.length > 20, `src를 제대로 못 읽었다: ${files.length}개`)
  const bad = files.filter((f) => {
    const text = readFileSync(f, 'utf8')
    return STATIC_FROM.test(text) || STATIC_BARE.test(text)
  })
  assert.deepEqual(bad.map((f) => path.relative(SRC, f)), [])
})

test('검사 꼴이 정적 import는 잡고 동적 import는 안 잡는다', () => {
  assert.ok(STATIC_FROM.test("import PriceChart, { prefetchHistory } from './PriceChart.jsx'"))
  assert.ok(STATIC_FROM.test("export { default } from './PriceChart.jsx'"))
  assert.ok(STATIC_BARE.test("import './PriceChart.jsx'"))
  assert.ok(!STATIC_FROM.test("p = import('./PriceChart.jsx')"))
})

test('그래프 조각을 받는 동적 import가 loadPriceChart.js에 있다', () => {
  const text = readFileSync(path.join(SRC, 'shells/my-brands-v2/loadPriceChart.js'), 'utf8')
  assert.match(text, /import\('\.\/PriceChart\.jsx'\)/)
})
