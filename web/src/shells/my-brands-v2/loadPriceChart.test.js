import test, { beforeEach } from 'node:test'
import assert from 'node:assert/strict'
import { loadPriceChart, resetPriceChartLoader } from './loadPriceChart.js'

beforeEach(() => resetPriceChartLoader())

// importRetry는 실패하면 600ms 쉬고 한 번 더 부른다. 그래서 한 번 실패한 호출은 load를 두 번 부른다.
test('import가 실패하면 다음 호출이 새로 부른다', async () => {
  let calls = 0
  const down = async () => { calls++; throw new Error('offline') }
  await assert.rejects(loadPriceChart(down), /offline/)
  assert.equal(calls, 2)
  const up = async () => { calls++; return { default: 'chart' } }
  const mod = await loadPriceChart(up)
  assert.equal(mod.default, 'chart')
  assert.equal(calls, 3)
})

test('기본 로더는 받는 동안 새로고침을 억제한다', async () => {
  // 기본 로더는 실제 import('./PriceChart.jsx')라 node에서 못 부른다. 소스로 withoutReload를 거치는지 본다.
  const { readFileSync } = await import('node:fs')
  const text = readFileSync(new URL('./loadPriceChart.js', import.meta.url), 'utf8')
  assert.match(text, /withoutReload\(\(\) => import\('\.\/PriceChart\.jsx'\)\)/)
})

test('성공한 뒤 다시 부르면 같은 promise고 다시 받지 않는다', async () => {
  let calls = 0
  const up = async () => { calls++; return { default: 'chart' } }
  const a = loadPriceChart(up)
  const b = loadPriceChart(up)
  assert.equal(a, b)
  await a
  assert.equal(loadPriceChart(up), a)
  assert.equal(calls, 1)
})
